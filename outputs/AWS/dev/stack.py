import json,sys
from pathlib import Path
resources={}
def ref(n):return {'Ref':n}
def arn(n):return {'Fn::GetAtt':[n,'Arn']}
def sub(s):return {'Fn::Sub':s}
def add(n,t,**p):resources[n]={'Type':'AWS::'+t,'Properties':p}
def allow(actions,res,**kw):return dict(Effect='Allow',Action=actions.split(),Resource=res,**kw)
def policy(*statements):return {'Version':'2012-10-17','Statement':list(statements)}
def key(n):
    add(n,'KMS::Key',EnableKeyRotation=True,Description='Project G fictional DEV '+n,KeyPolicy=policy(allow('kms:*','*',Principal={'AWS':sub('arn:aws:iam::${AWS::AccountId}:root')}),allow('kms:Encrypt kms:Decrypt kms:GenerateDataKey* kms:ReEncrypt* kms:Describe*','*',Principal={'Service':'logs.ca-central-1.amazonaws.com'},Condition={'ArnLike':{'kms:EncryptionContext:aws:logs:arn':sub('arn:aws:logs:ca-central-1:${AWS::AccountId}:log-group:/aws/lambda/project-g-fixture-*')}})))
for n in ('ObjectsKey','JobsKey','AuditKey'):key(n)
add('Bucket','S3::Bucket',BucketName=sub('project-g-synthetic-dev-${AWS::AccountId}-ca-central-1'),OwnershipControls={'Rules':[{'ObjectOwnership':'BucketOwnerEnforced'}]},PublicAccessBlockConfiguration={x:True for x in ['BlockPublicAcls','BlockPublicPolicy','IgnorePublicAcls','RestrictPublicBuckets']},VersioningConfiguration={'Status':'Enabled'},BucketEncryption={'ServerSideEncryptionConfiguration':[{'ServerSideEncryptionByDefault':{'SSEAlgorithm':'aws:kms','KMSMasterKeyID':arn('ObjectsKey')},'BucketKeyEnabled':True}]},LifecycleConfiguration={'Rules':[{'Id':'AbortIncomplete','Status':'Enabled','AbortIncompleteMultipartUpload':{'DaysAfterInitiation':1}}]})
def deny(action,res,cond):return dict(Principal='*',Effect='Deny',Action=action,Resource=res,Condition=cond)
objects=sub('${Bucket.Arn}/*')
add('BucketPolicy','S3::BucketPolicy',Bucket=ref('Bucket'),PolicyDocument=policy(deny('s3:*',[arn('Bucket'),objects],{'Bool':{'aws:SecureTransport':'false'}}),deny('s3:PutObject',[sub('${Bucket.Arn}/'+x+'/*') for x in ['intake','derived','approved','build','selftest']],{'StringNotEquals':{'s3:x-amz-server-side-encryption-aws-kms-key-id':arn('ObjectsKey')}})))
def attr(k):return {'AttributeName':k,'AttributeType':'S'}
def schema(k,t='HASH'):return {'AttributeName':k,'KeyType':t}
add('Records','DynamoDB::Table',BillingMode='PAY_PER_REQUEST',AttributeDefinitions=[attr(x) for x in ('id','timeline','sortDate')],KeySchema=[schema('id')],GlobalSecondaryIndexes=[{'IndexName':'Timeline','KeySchema':[schema('timeline'),schema('sortDate','RANGE')],'Projection':{'ProjectionType':'KEYS_ONLY'}}],SSESpecification={'SSEEnabled':True,'SSEType':'KMS','KMSMasterKeyId':arn('JobsKey')},PointInTimeRecoverySpecification={'PointInTimeRecoveryEnabled':True})
for kind in ['Text','Image','Audio','Video']:
    lower=kind.lower()
    q=kind+'Queue';dl=kind+'Dead'
    add(dl,'SQS::Queue',KmsMasterKeyId=arn('JobsKey'),MessageRetentionPeriod=1209600)
    add(q,'SQS::Queue',KmsMasterKeyId=arn('JobsKey'),VisibilityTimeout=600,RedrivePolicy={'deadLetterTargetArn':arn(dl),'maxReceiveCount':3})
    for target in (q,dl):add(target+'Policy','SQS::QueuePolicy',Queues=[ref(target)],PolicyDocument=policy(deny('sqs:*',arn(target),{'Bool':{'aws:SecureTransport':'false'}})))
    add(kind+'Alarm','CloudWatch::Alarm',Namespace='AWS/SQS',MetricName='ApproximateNumberOfMessagesVisible',Statistic='Maximum',Period=60,EvaluationPeriods=1,ComparisonOperator='GreaterThanThreshold',Threshold=0,TreatMissingData='notBreaching',Dimensions=[dict(Name='QueueName',Value={'Fn::GetAtt':[dl,'QueueName']})])
    if len(sys.argv)<2:continue
    name='project-g-fixture-'+lower
    log=kind+'Log'
    add(log,'Logs::LogGroup',LogGroupName='/aws/lambda/'+name,KmsKeyId=arn('AuditKey'),RetentionInDays=30)
    statements=[allow('s3:GetObjectVersion s3:GetObjectVersionTagging',sub('${Bucket.Arn}/intake/*')),allow('s3:PutObject',[sub('${Bucket.Arn}/'+prefix+lower+'/*') for prefix in ['derived/','selftest/']]),allow('kms:Decrypt kms:GenerateDataKey',arn('ObjectsKey'),Condition={'StringEquals':{'kms:ViaService':'s3.ca-central-1.amazonaws.com'}}),allow('kms:Decrypt',arn('JobsKey'),Condition={'StringEquals':{'kms:ViaService':'sqs.ca-central-1.amazonaws.com'}}),allow('dynamodb:GetItem dynamodb:UpdateItem',arn('Records')),allow('sqs:ReceiveMessage sqs:DeleteMessage sqs:GetQueueAttributes',arn(q)),allow('logs:CreateLogStream logs:PutLogEvents',arn(log))]
    statements.append(allow('kms:Decrypt kms:DescribeKey',arn('JobsKey'),Condition={'StringLike':{'kms:ViaService':'dynamodb.*.amazonaws.com'}}))
    if kind in ('Video','Audio'):
        statements.extend([allow('transcribe:StartTranscriptionJob transcribe:GetTranscriptionJob',sub('arn:aws:transcribe:ca-central-1:${AWS::AccountId}:transcription-job/pg-dev-*')),allow('s3:GetObject',[sub('${Bucket.Arn}/'+prefix+lower+'/*') for prefix in ['derived/','selftest/']]),allow('kms:Decrypt kms:GenerateDataKey kms:DescribeKey',arn('ObjectsKey'),Condition={'StringEquals':{'kms:ViaService':'transcribe.ca-central-1.amazonaws.com'}})])
    add(kind+'Role', 'IAM::Role',AssumeRolePolicyDocument=policy(allow('sts:AssumeRole','*',Principal={'Service':'lambda.amazonaws.com'})),Policies=[dict(PolicyName='ProcessFictional'+kind,PolicyDocument=policy(*statements))])
    del resources[kind+'Role']['Properties']['AssumeRolePolicyDocument']['Statement'][0]['Resource']
    add(kind,'Lambda::Function',FunctionName=name,Role=arn(kind+'Role'),Runtime='python3.12',Handler='pipeline.handler',Timeout=90,MemorySize=1536,Code={'S3Bucket':ref('Bucket'),'S3Key':sys.argv[1]},Environment={'Variables':dict(BUCKET=ref('Bucket'),TABLE=ref('Records'),KEY=arn('ObjectsKey'),KIND=lower,SOURCE_ARN=arn(q))})
    add(kind+'Source','Lambda::EventSourceMapping',BatchSize=1,FunctionName=ref(kind),EventSourceArn=arn(q),FunctionResponseTypes=['ReportBatchItemFailures'],ScalingConfig={'MaximumConcurrency':2})
if len(sys.argv)>1:
    add('TranscriptReady','Events::Rule',EventPattern={'source':['aws.transcribe'],'detail-type':['Transcribe Job State Change'],'detail':{'TranscriptionJobName':[{'prefix':'pg-dev-video-'}],'TranscriptionJobStatus':['COMPLETED']}},Targets=[{'Id':'VideoWorker','Arn':arn('Video')}])
    add('AudioReady','Events::Rule',EventPattern={'source':['aws.transcribe'],'detail-type':['Transcribe Job State Change'],'detail':{'TranscriptionJobName':[{'prefix':'pg-dev-audio-'}],'TranscriptionJobStatus':['COMPLETED']}},Targets=[{'Id':'AudioWorker','Arn':arn('Audio')}])
    add('NotifyAudio','Lambda::Permission',FunctionName=ref('Audio'),Action='lambda:InvokeFunction',Principal='events.amazonaws.com',SourceArn=arn('AudioReady'))
    add('NotifyVideo','Lambda::Permission',FunctionName=ref('Video'),Action='lambda:InvokeFunction',Principal='events.amazonaws.com',SourceArn=arn('TranscriptReady'))
add('Activity','Logs::LogGroup',LogGroupName='/aws/lambda/project-g-fixture-activity',KmsKeyId=arn('AuditKey'),RetentionInDays=30)
rule=sub('arn:aws:events:ca-central-1:${AWS::AccountId}:rule/DO-NOT-DELETE-AmazonGuardDutyMalwareProtectionS3*')
scanner='malware-protection-plan.guardduty.amazonaws.com'
scanTrust=policy(dict(Effect='Allow',Action='sts:AssumeRole',Principal={'Service':scanner},Condition={'StringEquals':{'aws:SourceAccount':ref('AWS::AccountId')}}))
scanPolicy=policy(
 allow('events:PutRule events:DeleteRule events:PutTargets events:RemoveTargets',rule,Condition={'StringEquals':{'events:ManagedBy':scanner}}),
 allow('events:DescribeRule events:ListTargetsByRule',rule),
 allow('s3:GetObject s3:GetObjectVersion s3:GetObjectTagging s3:GetObjectVersionTagging s3:PutObjectTagging s3:PutObjectVersionTagging',sub('${Bucket.Arn}/intake/*')),
 allow('s3:ListBucket s3:GetBucketNotification s3:PutBucketNotification',arn('Bucket')),
 allow('s3:PutObject',sub('${Bucket.Arn}/malware-protection-resource-validation-object')),
 allow('kms:GenerateDataKey kms:Decrypt',arn('ObjectsKey'),Condition={'StringEquals':{'kms:ViaService':'s3.ca-central-1.amazonaws.com'}}))
add('ScanRole','IAM::Role',AssumeRolePolicyDocument=scanTrust,Policies=[dict(PolicyName='ScanIntake',PolicyDocument=scanPolicy)])
add('Scan','GuardDuty::MalwareProtectionPlan',Role=arn('ScanRole'),ProtectedResource={'S3Bucket':{'BucketName':ref('Bucket'),'ObjectPrefixes':['intake/']}},Actions={'Tagging':{'Status':'ENABLED'}})
outputs={n:{'Value':arn(n) if n.endswith('Key') else ref(n)} for n in resources if n in ['Bucket','Records','ObjectsKey'] or n.endswith('Queue')}
Path('FictionalDev.json').write_text(json.dumps(dict(Resources=resources,Outputs=outputs),separators=(',',':')))
