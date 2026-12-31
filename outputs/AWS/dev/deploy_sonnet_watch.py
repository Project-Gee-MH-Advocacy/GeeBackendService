"""Deploy only the DEV quota watcher. Never upload the chat library or contract."""
from pathlib import Path
import boto3,io,zipfile,json,hashlib,sys
import sonnet,fictional_chat
from sonnet_watch import NAME,ACCOUNT,REGION
ROOT=Path(__file__).parent
STACK='project-gee-sonnet-watch-dev'
def require(value):
    if not value:raise RuntimeError('DEV prerequisite failed')
def template(table,mailbox,code,log_key,table_key):
    resources={}
    def add(id,kind,**kw):
        resources[id]=dict(Type='AWS::'+kind,Properties=kw)
    def arn(x):return {'Fn::GetAtt':[x,'Arn']}
    def policy(*items):return dict(Version='2012-10-17',Statement=items)
    def allow(actions,resource,**kw):
        return dict(Effect='Allow',Action=actions.split(),Resource=resource,**kw)
    log='/aws/lambda/'+NAME
    profile=f'arn:aws:bedrock:{REGION}:{ACCOUNT}:inference-profile/{sonnet.PROFILE}'
    rule=f'arn:aws:events:{REGION}:{ACCOUNT}:rule/{NAME}'
    add('Logs','Logs::LogGroup',LogGroupName=log,KmsKeyId=log_key,RetentionInDays=30)
    add('ChatLogs','Logs::LogGroup',LogGroupName='/aws/lambda/'+fictional_chat.NAME,KmsKeyId=log_key,RetentionInDays=30)
    def items(actions,*keys):
        return allow(actions,f'arn:aws:dynamodb:{REGION}:{ACCOUNT}:table/{table}',
            Condition={'ForAllValues:StringEquals':{'dynamodb:LeadingKeys':list(keys)},'Null':{'dynamodb:LeadingKeys':'false'}})
    common=[
      allow('kms:Decrypt kms:Encrypt kms:GenerateDataKey kms:DescribeKey',table_key,
        Condition={'StringEquals':{'kms:ViaService':'dynamodb.ca-central-1.amazonaws.com'}}),
      allow('servicequotas:GetServiceQuota bedrock:GetModelInvocationLoggingConfiguration','*',Condition={'StringEquals':{'aws:RequestedRegion':REGION}}),
      allow('bedrock:GetInferenceProfile',profile)]
    chat_access=policy(*common,
      allow('logs:CreateLogStream logs:PutLogEvents',arn('ChatLogs')),
      items('dynamodb:GetItem',sonnet.ACTIVATION),items('dynamodb:PutItem','dev#sonnet-probe'),
      allow('bedrock:InvokeModel',profile),
      allow('bedrock:InvokeModel',sorted(sonnet.DESTINATIONS),Condition={'StringEquals':{'bedrock:InferenceProfileArn':profile}}))
    add('ChatRole','IAM::Role',AssumeRolePolicyDocument=policy(dict(Effect='Allow',Action='sts:AssumeRole',Principal={'Service':'lambda.amazonaws.com'})),
        Policies=[dict(PolicyName='DevFictionalChat',PolicyDocument=chat_access)])
    add('Chat','Lambda::Function',FunctionName=fictional_chat.NAME,Role=arn('ChatRole'),Runtime='python3.12',Handler='fictional_chat.handler',
        Code=code,MemorySize=256,Timeout=35,Environment={'Variables':{'TABLE':table}})
    access=policy(*common,
      allow('logs:CreateLogStream logs:PutLogEvents',arn('Logs')),
      items('dynamodb:GetItem dynamodb:PutItem dynamodb:UpdateItem',sonnet.ACTIVATION),
      allow('lambda:InvokeFunction',arn('Chat')),
      allow('events:DisableRule',rule),
      allow('ses:GetEmailIdentity',f'arn:aws:ses:{REGION}:{ACCOUNT}:identity/{mailbox}'),
      allow('ses:SendEmail',f'arn:aws:ses:{REGION}:{ACCOUNT}:identity/{mailbox}',Condition={
        'StringEquals':{'ses:FromAddress':mailbox},'ForAllValues:StringEquals':{'ses:Recipients':[mailbox]},'Null':{'ses:Recipients':'false'}}))
    add('Role','IAM::Role',AssumeRolePolicyDocument=policy(allow('sts:AssumeRole','*',Principal={'Service':'lambda.amazonaws.com'})),
        Policies=[dict(PolicyName='DevQuotaWatch',PolicyDocument=access)])
    del resources['Role']['Properties']['AssumeRolePolicyDocument']['Statement'][0]['Resource']
    add('Check','Lambda::Function',FunctionName=NAME,Role=arn('Role'),Runtime='python3.12',Handler='sonnet_watch.handler',
        Code=code,MemorySize=256,Timeout=50,Environment={'Variables':{'TABLE':table,'OWNER':mailbox}})
    add('Retries','Lambda::EventInvokeConfig',FunctionName={'Ref':'Check'},Qualifier='$LATEST',MaximumRetryAttempts=0,MaximumEventAgeInSeconds=300)
    add('AllowSchedule','Lambda::Permission',Action='lambda:InvokeFunction',Principal='events.amazonaws.com',
        FunctionName=arn('Check'),SourceArn=rule,SourceAccount=ACCOUNT)
    add('Timer','Events::Rule',Name=NAME,State='ENABLED',ScheduleExpression='rate(30 minutes)',
        Targets=[dict(Arn=arn('Check'),Id='CheckSonnet',Input=json.dumps({'operation':'check-dev-quota'}),
                      RetryPolicy=dict(MaximumRetryAttempts=2,MaximumEventAgeInSeconds=300))])
    resources['Timer']['DependsOn']=['AllowSchedule','Retries']
    for metric,namespace,dimension in [('Errors','AWS/Lambda','FunctionName'),('FailedInvocations','AWS/Events','RuleName')]:
        add(metric,'CloudWatch::Alarm',AlarmName='ProjectGee-DEV-Sonnet'+metric,Namespace=namespace,MetricName=metric,
            Statistic='Sum',Dimensions=[dict(Name=dimension,Value=NAME)],Period=300,EvaluationPeriods=1,
            Threshold=1,ComparisonOperator='GreaterThanOrEqualToThreshold',TreatMissingData='notBreaching')
    return json.dumps(dict(Resources=resources))

def deploy():
    session=boto3.Session(profile_name='project-g-dev',region_name=REGION)
    require(session.client('sts').get_caller_identity()['Account']==ACCOUNT)
    cf=session.client('cloudformation')
    def outputs(name):
        s=cf.describe_stacks(StackName=name)['Stacks'][0]
        require(s['StackStatus'] in ('CREATE_COMPLETE','UPDATE_COMPLETE'))
        if name=='project-g-identity-dev':require({'Key':'Environment','Value':'DEV'} in s['Tags'])
        return {x['OutputKey']:x['OutputValue'] for x in s['Outputs']}
    table=outputs('project-g-identity-dev')['SessionTable']
    require(table.startswith('project-g-identity-dev-Sessions-'))
    db=session.resource('dynamodb').Table(table)
    require(db.sse_description['Status']=='ENABLED')
    require(db.get_item(Key={'pk':sonnet.ACTIVATION},ConsistentRead=True).get('Item',{}).get('state')!='verified')
    logs=session.client('logs').describe_log_groups(logGroupNamePrefix='/aws/lambda/project-g-fixture-activity')
    log_key=next(x['kmsKeyId'] for x in logs['logGroups'] if x['logGroupName']=='/aws/lambda/project-g-fixture-activity')
    mail=session.client('sesv2')
    owners=[]
    params={}
    while True:
        page=mail.list_email_identities(**params)
        for row in page['EmailIdentities']:
            if row['IdentityType']!='EMAIL_ADDRESS':continue
            identity=mail.get_email_identity(EmailIdentity=row['IdentityName'])
            if identity['VerifiedForSendingStatus'] and {'Key':'ProjectGee','Value':'SoleDevMailbox'} in identity.get('Tags',[]):owners.append(row['IdentityName'])
        if not page.get('NextToken'):break
        params={'NextToken':page['NextToken']}
    require(len(owners)==1)
    assets=outputs('project-g-synthetic-dev')
    require(assets['Bucket']=='project-g-synthetic-dev-436001847949-ca-central-1')
    stream=io.BytesIO()
    with zipfile.ZipFile(stream,'w',zipfile.ZIP_DEFLATED) as z:
        for name in ('sonnet.py','sonnet_watch.py','fictional_chat.py'):
            z.writestr(zipfile.ZipInfo(name), (ROOT/name).read_bytes())
    data=stream.getvalue()
    key='build/sonnet-watch/'+hashlib.sha256(data).hexdigest()+'.zip'
    result=session.client('s3').put_object(Bucket=assets['Bucket'],Key=key,Body=data,ServerSideEncryption='aws:kms',
            SSEKMSKeyId=assets['ObjectsKey'],ChecksumAlgorithm='SHA256')
    require(result['SSEKMSKeyId']==assets['ObjectsKey'] and result.get('VersionId'))
    code=dict(S3Bucket=assets['Bucket'],S3Key=key,S3ObjectVersion=result['VersionId'])
    body=template(table,owners[0],code,log_key,db.sse_description["KMSMasterKeyArn"])
    cf.validate_template(TemplateBody=body)
    op=sys.argv[1]
    require(op in ('create','update'))
    getattr(cf,op+'_stack')(StackName=STACK,TemplateBody=body,Capabilities=['CAPABILITY_IAM'],
        Tags=[dict(Key='Environment',Value='DEV'),dict(Key='Project',Value='ProjectGee')])
    print('Started',op,flush=True)
    cf.get_waiter('stack_'+op+'_complete').wait(StackName=STACK,WaiterConfig=dict(Delay=5,MaxAttempts=90))
    print('Verified stack',STACK)
if __name__=='__main__':deploy()
