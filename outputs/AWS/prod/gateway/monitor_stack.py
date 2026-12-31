"""Independent PROD synthetic browser monitor. Never attach the DEV build role."""
import base64, json, zlib
from pathlib import Path
here=Path(__file__).resolve().parent
name='project-gee-prod-gateway'
group='/project-g/public/answer-gateway'
def ref(k):return {'Ref':k}
def arn(k):return {'Fn::GetAtt':[k,'Arn']}
def sub(s):return {'Fn::Sub':s}
def policy(*rows):return dict(Version='2012-10-17',Statement=list(rows))
def allow(actions,resources,**kw):
    return dict(Effect='Allow',Action=actions.split(),Resource=resources,**kw)
def role(svc,source,*rows):
    trust=allow('sts:AssumeRole','*',Principal={'Service':svc+'.amazonaws.com'},
       Condition={'StringEquals':{'aws:SourceAccount':ref('AWS::AccountId')},'ArnEquals':{'aws:SourceArn':sub(source)}})
    del trust['Resource']
    return dict(AssumeRolePolicyDocument=policy(trust),
                Policies=[dict(PolicyName='FictionalChecksOnly',PolicyDocument=policy(*rows))])
def install(f,target):
    encoded=base64.b64encode(zlib.compress(f.read_bytes(),9)).decode()
    return f"""python -c "import base64,zlib;open('{target}','wb').write(zlib.decompress(base64.b64decode('{encoded}')))" """
def spec():
    commands=['mkdir -p public-preview AWS/dev AWS/prod/gateway',
        install(here.parents[1]/'dev/gateway.py','AWS/dev/gateway.py'),
        install(here/'monitor.py','AWS/prod/gateway/monitor.py'),
        install(here/'monitor.cjs','AWS/prod/gateway/monitor.cjs')]
    for key in ['index.html','style.css','Project-G.svg']:
        commands.append('aws s3api get-object --bucket "$SITE_BUCKET" --key '+key+' public-preview/'+key+' >/dev/null')
    commands.append('CI=true python AWS/prod/gateway/monitor.py public-preview')
    return json.dumps(dict(version='0.2',phases={
      'install':{'runtime-versions':{'python':'3.12','nodejs':24},
       'commands':['npm install --no-save --ignore-scripts playwright@1.62.1','npx playwright install --with-deps chromium']},
      'build':{'commands':commands}}),separators=(',',':'))
r={}
def add(k,kind,**p):r[k]=dict(Type='AWS::'+kind,Properties=p)
add('Log','Logs::LogGroup',LogGroupName=group,KmsKeyId=ref('SiteKey'),RetentionInDays=30)
add('Runner','IAM::Role',**role('codebuild','arn:aws:codebuild:${AWS::Region}:${AWS::AccountId}:project/'+name,
    allow('logs:CreateLogStream logs:PutLogEvents',arn('Log')),
    allow('s3:GetObject',[sub('arn:aws:s3:::${SiteBucket}/'+key) for key in ('index.html','style.css','Project-G.svg')]),
    allow('kms:Decrypt',ref('SiteKey'),Condition={'StringEquals':{'kms:ViaService':'s3.ca-central-1.amazonaws.com'}})))
add('Probe','CodeBuild::Project',Name=name,Source=dict(Type='NO_SOURCE',BuildSpec=spec()),
    Artifacts=dict(Type='NO_ARTIFACTS'),ServiceRole=arn('Runner'),TimeoutInMinutes=10,
    ConcurrentBuildLimit=1, Environment=dict(Type='LINUX_CONTAINER',ComputeType='BUILD_GENERAL1_SMALL',
        Image='aws/codebuild/standard:7.0',PrivilegedMode=False,
        EnvironmentVariables=[dict(Name='SITE_BUCKET',Value=ref('SiteBucket'))]),
    LogsConfig={'CloudWatchLogs':dict(Status='ENABLED',GroupName=ref('Log'))})
add('Trigger','IAM::Role',**role('events','arn:aws:events:${AWS::Region}:${AWS::AccountId}:rule/'+name,
    allow('codebuild:StartBuild',arn('Probe'))))
add('Schedule','Events::Rule',Name=name,ScheduleExpression='rate(6 hours)',State='DISABLED',
    Targets=[dict(Id='Probe',Arn=arn('Probe'),RoleArn=arn('Trigger'),RetryPolicy=dict(MaximumRetryAttempts=1,MaximumEventAgeInSeconds=600))])
print(json.dumps(dict(Parameters={'SiteBucket':{'Type':'String'},'SiteKey':{'Type':'String'}}, Resources=r),indent=2))
