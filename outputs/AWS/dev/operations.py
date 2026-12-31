"""Build DEV-only alerting, dashboard and backup resources."""
import json,sys
from pathlib import Path
def build(table):
    if not table.startswith('project-g-synthetic-dev-Records-') or not table.replace('-','').isalnum():raise ValueError()
    resources={}
    def add(name,kind,**props):
        resources[name]=dict(Type='AWS::'+kind,Properties=props)
    def ref(name):return {'Ref':name}
    def arn(name):return {'Fn::GetAtt':[name,'Arn']}
    def policy(*statements):return dict(Version='2012-10-17',Statement=statements)
    def allow(principal,action,res='*',**args):
        return dict(Principal=principal,Action=action,Effect='Allow',Resource=res,**args)
    root='arn:aws:iam::436001847949:root'
    tab='arn:aws:dynamodb:ca-central-1:436001847949:table/'+table
    events={'Service':'events.amazonaws.com'}
    add('OpsKey','KMS::Key',EnableKeyRotation=True,KeyPolicy=policy(
        allow({'AWS':root},'kms:*'),
        allow(events,['kms:GenerateDataKey','kms:Decrypt'],Condition={'StringEquals':{'kms:ViaService':'sqs.ca-central-1.amazonaws.com'}})))
    add('Alerts','SQS::Queue',KmsMasterKeyId=arn('OpsKey'),MessageRetentionPeriod=1209600)
    add('Notification','Events::Rule',EventPattern={'source':['aws.cloudwatch'],'detail-type':['CloudWatch Alarm State Change'],
        'detail':{'alarmName':[{'prefix':'ProjectGee-DEV-'},{'prefix':'project-g-synthetic-dev-'}],'state':{'value':['ALARM']}}},
        Targets=[dict(Id='Operations',Arn=arn('Alerts'))])
    add('AlertPolicy','SQS::QueuePolicy',Queues=[ref('Alerts')],PolicyDocument=policy(
        allow(events,'sqs:SendMessage',arn('Alerts'),Condition={'ArnEquals':{'aws:SourceArn':arn('Notification')}}),
        dict(Principal='*',Effect='Deny',Action='sqs:*',Resource=arn('Alerts'),Condition={'Bool':{'aws:SecureTransport':'false'}})))
    group='/aws/lambda/project-g-fixture-activity'
    namespace='ProjectGee/DEV'
    alarms=[]
    def alarm(name,metric,limit,ns=namespace,dimensions=None,stat='Sum',period=60):
        add(name,'CloudWatch::Alarm',AlarmName='ProjectGee-DEV-'+name,MetricName=metric,Namespace=ns,
            Dimensions=dimensions or [],Statistic=stat,Period=period,EvaluationPeriods=1,ComparisonOperator='GreaterThanOrEqualToThreshold',
            Threshold=limit,TreatMissingData='notBreaching')
        alarms.append(arn(name))
    for name,pattern,source,threshold in [('AccessDenied','{ $.result = "Denied" }',group,5),
        ('LoginDenied','{ $.status >= 400 }','/project-g/dev/private/login',5)]:
        add(name+'Filter','Logs::MetricFilter',LogGroupName=source,FilterPattern=pattern,
            MetricTransformations=[dict(MetricNamespace=namespace,MetricName=name,MetricValue='1')])
        alarm(name,name,threshold)
    alarm('RecoveryFailure','RecoveryFailure',1)
    alarm('AlertTest','AlertTest',1)
    alarm('FailedBackup','NumberOfBackupJobsFailed',1,'AWS/Backup',[dict(Name='Resource Type',Value='DynamoDB')],period=300)
    for kind in ['Text','Image','Audio','Video']:
        function='project-g-fixture-'+kind.lower()
        alarm(kind+'Errors','Errors',1,'AWS/Lambda',[dict(Name='FunctionName',Value=function)])
        add(kind+'Filter','Logs::MetricFilter',LogGroupName='/aws/lambda/'+function,FilterPattern='{ $.status = "failed" }',
            MetricTransformations=[dict(MetricNamespace=namespace,MetricName='ProcessingFailure',MetricValue='1')])
    alarm('ProcessingFailure','ProcessingFailure',1)
    add('BackupVault','Backup::BackupVault',BackupVaultName='project-gee-synthetic-dev',EncryptionKeyArn=arn('OpsKey'))
    keys=['arn:aws:kms:ca-central-1:436001847949:key/d75c9b02-9eb3-454f-9e68-dfc349387b0f',arn('OpsKey')]
    add('BackupRole','IAM::Role',AssumeRolePolicyDocument=policy(dict(Effect='Allow',Principal={'Service':'backup.amazonaws.com'},Action='sts:AssumeRole')),
        Policies=[dict(PolicyName='SyntheticRecordsOnly',PolicyDocument=policy(
           dict(Effect='Allow',Action=['dynamodb:StartAwsBackupJob','dynamodb:CreateBackup','dynamodb:DescribeTable','dynamodb:ListTagsOfResource'],Resource=tab),
           dict(Effect='Allow',Action=['dynamodb:DescribeBackup','dynamodb:DeleteBackup'],Resource=tab+'/backup/*'),
           dict(Effect='Allow',Action=['kms:DescribeKey','kms:Decrypt','kms:GenerateDataKey','kms:ReEncryptFrom','kms:ReEncryptTo','kms:GenerateDataKeyWithoutPlaintext'],Resource=keys),
           dict(Effect='Allow',Action='kms:CreateGrant',Resource=keys,Condition={'Bool':{'kms:GrantIsForAWSResource':'true'}}),
           dict(Effect='Allow',Action='backup:DescribeBackupVault',Resource={'Fn::GetAtt':['BackupVault','BackupVaultArn']})))])
    add('Daily','Backup::BackupPlan',BackupPlan=dict(BackupPlanName='project-gee-dev-daily',BackupPlanRule=[
        dict(RuleName='DailySynthetic',ScheduleExpression='cron(0 7 * * ? *)',TargetBackupVault=ref('BackupVault'),Lifecycle=dict(DeleteAfterDays=7))]))
    add('Selection','Backup::BackupSelection',BackupPlanId=ref('Daily'),BackupSelection=dict(SelectionName='SyntheticRecords',IamRoleArn=arn('BackupRole'),Resources=[tab]))
    widgets=[dict(type='alarm',x=0,y=0,width=24,height=5,properties={'title':'DEV security and processing','alarms':['arn:aws:cloudwatch:ca-central-1:436001847949:alarm:ProjectGee-DEV-'+k for k,r in resources.items() if r['Type']=='AWS::CloudWatch::Alarm']})]
    for y,title,query in [(5,'Access and record events',"SOURCE '"+group+"' | fields @timestamp, uid, account, action, target, result, source | sort @timestamp desc | limit 100"),
       (13,'Sign-in requests',"SOURCE '/project-g/dev/private/login' | fields @timestamp, id, action, status | filter ispresent(id) | sort @timestamp desc | limit 100")]:
        widgets.append(dict(type='log',x=0,y=y,width=24,height=8,properties=dict(region='ca-central-1',title=title,view='table',query=query)))
    add('Dashboard','CloudWatch::Dashboard',DashboardName='ProjectGee-DEV',DashboardBody=json.dumps(dict(widgets=widgets)))
    return dict(Resources=resources,Outputs={'AlertQueue':{'Value':ref('Alerts')},'BackupRoleArn':{'Value':arn('BackupRole')}})
if __name__=='__main__':Path(sys.argv[2]).write_text(json.dumps(build(sys.argv[1]),indent=2))
