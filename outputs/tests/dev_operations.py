"""Opt-in. Exercise DEV-only alarm delivery and the assigned AWS Backup role."""
import boto3,time,json,sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/dev'))
from integration import configure
from pipeline import require
def run():
    store=configure()
    cf=boto3.client('cloudformation')
    stack=cf.describe_stacks(StackName='project-gee-operations-dev')['Stacks'][0]
    require(stack['StackStatus'] in ('CREATE_COMPLETE','UPDATE_COMPLETE'))
    out={x['OutputKey']:x['OutputValue'] for x in stack['Outputs']}
    backup=boto3.client('backup')
    q=boto3.client('sqs')
    cw=boto3.client('cloudwatch')
    require(len(cw.describe_alarms(AlarmNamePrefix='ProjectGee-DEV-')['MetricAlarms'])>=10)
    require('fixture-activity' in cw.get_dashboard(DashboardName='ProjectGee-DEV')['DashboardBody'])
    url=out['AlertQueue']
    require(q.get_queue_attributes(QueueUrl=url,AttributeNames=['KmsMasterKeyId'])['Attributes']['KmsMasterKeyId'])
    canary=cw.describe_alarms(AlarmNames=['ProjectGee-DEV-AlertTest'])['MetricAlarms'][0]
    require(canary['MetricName']=='AlertTest' and canary['Namespace']=='ProjectGee/DEV')
    if canary['StateValue']=='ALARM':
        cw.set_alarm_state(AlarmName=canary['AlarmName'],StateValue='OK',StateReason='Reset the isolated synthetic test only')
    start=time.time()
    cw.put_metric_data(Namespace='ProjectGee/DEV',MetricData=[dict(MetricName='AlertTest',Value=1,Unit='Count')])
    print('Dashboard and encryption checked, DEV test metric emitted',flush=True)
    job=backup.start_backup_job(BackupVaultName='project-gee-synthetic-dev',ResourceArn=store.table.table_arn,
        IamRoleArn=out['BackupRoleArn'],Lifecycle={'DeleteAfterDays':7})['BackupJobId']
    print('Scheduled role backup',job,flush=True)
    notified=False
    for _ in range(240):
        b=backup.describe_backup_job(BackupJobId=job)
        if b['State'] in ('FAILED','ABORTED','EXPIRED'):raise RuntimeError(b.get('StatusMessage'))
        if not notified:
            for msg in q.receive_message(QueueUrl=url,MaxNumberOfMessages=10,WaitTimeSeconds=5,AttributeNames=['SentTimestamp']).get('Messages',[]):
                detail=json.loads(msg['Body'])['detail']
                if detail.get('alarmName')=='ProjectGee-DEV-AlertTest' and int(msg['Attributes']['SentTimestamp'])>=int(start*1000):
                    require(detail['state']['value']=='ALARM')
                    q.delete_message(QueueUrl=url,ReceiptHandle=msg['ReceiptHandle'])
                    print('DEV alarm received in encrypted alert queue',flush=True)
                    notified=True
                else:q.change_message_visibility(QueueUrl=url,ReceiptHandle=msg['ReceiptHandle'],VisibilityTimeout=15)
        if notified and b['State']=='COMPLETED':
            print('AWS Backup completed',flush=True)
            return
        time.sleep(5)
    raise TimeoutError('Verify alert queue and backup status')
if __name__=='__main__':run()
