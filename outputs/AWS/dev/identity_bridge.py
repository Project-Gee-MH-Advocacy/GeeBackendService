"""Local DEV broker. Reads private child-process pipes only. No web listener."""
import json,sys,boto3,re,secrets,os,contextlib,time
from urllib.parse import parse_qsl,urlencode
from botocore.exceptions import ClientError

s=boto3.Session(profile_name='project-g-dev',region_name='ca-central-1')
if s.client('sts').get_caller_identity()['Account']!='436001847949':raise RuntimeError('account')
stack=s.client('cloudformation').describe_stacks(StackName='project-g-identity-dev')['Stacks'][0]
if stack['StackStatus'] not in ('CREATE_COMPLETE','UPDATE_COMPLETE') or {'Key':'Environment','Value':'DEV'} not in stack['Tags']:
    raise RuntimeError('DEV stack unavailable')
o={x['OutputKey']:x['OutputValue'] for x in stack['Outputs']}
pool=o['Pool']
idp=s.client('cognito-idp')
if idp.describe_user_pool(UserPoolId=pool)['UserPool']['Name']!='project-g-synthetic-identity-dev':
    raise RuntimeError('wrong pool')
table=s.resource('dynamodb').Table(o['SessionTable'])
worker=s.client('lambda')
vault=s.client('secretsmanager')
users={}
run=secrets.token_hex(6)
host='127.0.0.1:47921'
# Keep the IAM worker's canonical origin. Separate the synthetic test pool names
# and secret version from an open interactive invitation.
testing=os.environ.get('GEE_LOGIN_TEST')=='1'
stage='test-'+run
version=None
def alias(name):
    return run+'-'+name if testing else name

def remove(sub):
    name=users[sub]
    table.delete_item(Key={'pk':'grant#'+sub})
    idp.admin_delete_user(UserPoolId=pool,Username=name)
    del users[sub]

desk=None
logs=s.client('logs')
activity='/aws/lambda/project-g-fixture-activity'
stream='desk-'+run
def request(r):
    global desk,version
    op=r['op']
    if op=='alarms':
        items=s.client('cloudwatch').describe_alarms(AlarmNamePrefix='ProjectGee-DEV-',StateValue='ALARM')['MetricAlarms']
        return [x['AlarmName'] for x in items]
    if op=='records':
        from casework import Desk
        if desk is None:desk=Desk(os.environ['GEE_DESK'])
        if r['task'] not in ('intake','poll','save','decide','inline','hydrate','index'):raise ValueError()
        with contextlib.redirect_stdout(sys.stderr):
            return getattr(desk,r['task'])(**r['args'])
    if op=='audit':
        row=r['event']
        if not re.fullmatch('[a-f0-9]{32}',row['uid']):raise ValueError()
        message=json.dumps({k:row[k] for k in ('uid','stamp','account','action','target','source','result','sessionRef','chain')})
        args=dict(logGroupName=activity,logStreamName=stream,logEvents=[dict(timestamp=int(time.time()*1000),message=message)])
        try:response=logs.put_log_events(**args)
        except logs.exceptions.ResourceNotFoundException:
            logs.create_log_stream(logGroupName=activity,logStreamName=stream)
            response=logs.put_log_events(**args)
        return not response.get('rejectedLogEventsInfo')
    if op=='invite':
        from invitations import send
        return send(s,r['email'],r['password'])
    if op=='create':
        name=r['username']
        if not re.fullmatch('[a-z0-9._-]{3,32}',name) or not re.fullmatch(r'[a-z0-9._+-]+@example\.invalid',r['email']):
            raise ValueError()
        if (name=='admin')!=(r['role']=='admin'):raise ValueError()
        name=alias(name)
        user=idp.admin_create_user(UserPoolId=pool,Username=name,TemporaryPassword=r['password'],
            MessageAction='SUPPRESS',UserAttributes=[dict(Name='email',Value=r['email'])])['User']
        sub=next(a['Value'] for a in user['Attributes'] if a['Name']=='sub')
        users[sub]=name
        try:
            table.put_item(Item=dict(pk='grant#'+sub,role=r['role'],active=True,verified=True,version=1),
                ConditionExpression='attribute_not_exists(pk)')
        except Exception:
            remove(sub)
            raise
        return sub
    if op=='revoke':
        sub=r['sub']
        if users[sub]==alias('admin'):raise ValueError()
        table.update_item(Key={'pk':'grant#'+sub},UpdateExpression='SET active=:off ADD #v :one',
            ExpressionAttributeNames={'#v':'version'},ExpressionAttributeValues={':off':False,':one':1},
            ConditionExpression='attribute_exists(pk)')
        idp.admin_disable_user(UserPoolId=pool,Username=users[sub])
        return True
    if op=='answers':
        if 'keys' in r:
            opts={'VersionStages':[stage]} if testing else {}
            version=vault.put_secret_value(SecretId=o['Answers'],SecretString=json.dumps({run:r['keys']}),**opts)['VersionId']
            return True
        return json.loads(vault.get_secret_value(SecretId=o['Answers'],VersionId=version)['SecretString'])[run]
    if op=='invoke':
        if testing and r['path'] in ('/admin','/sign-in'):
            r['body']=urlencode([(k,alias(v) if k=='username' else v) for k,v in parse_qsl(r['body'],keep_blank_values=True)])
        event=dict(rawPath=r['path'],headers={'origin':'https://'+host,'content-type':'application/x-www-form-urlencoded'},
          requestContext={'domainName':host,'http':{'method':'POST','sourceIp':'127.0.0.1'}},
          cookies=r['cookies'],body=r['body'])
        out=worker.invoke(FunctionName=o['LoginFunction'],Payload=json.dumps(event).encode())
        if 'FunctionError' in out:raise RuntimeError('worker')
        result=json.load(out['Payload'])
        return dict(status=result['statusCode'],body=json.loads(result['body']),cookies=result['cookies'],
                    requestId=out['ResponseMetadata']['RequestId'])
    raise ValueError()

try:
    for line in sys.stdin:
        try:
            response={'result':request(json.loads(line))}
        except Exception as e:
            print('DEV broker',e.response['Error']['Code'] if isinstance(e,ClientError) else type(e).__name__,file=sys.stderr)
            response={'error':True}
        print(json.dumps(response),flush=True)
finally:
    failures=0
    for sub in list(users):
        try:remove(sub)
        except Exception:failures+=1
    if testing and version:
        vault.update_secret_version_stage(SecretId=o['Answers'],VersionStage=stage,RemoveFromVersionId=version)
    if failures:raise RuntimeError('DEV cleanup incomplete')
