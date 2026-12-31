"""Exercise backup, restoration and version rollback on the synthetic stack only."""
import boto3,hashlib,os,secrets,time
from integration import configure
from pipeline import require,now

def run():
    store=configure()
    db=boto3.client('dynamodb')
    name=store.table.name
    require(name.startswith('project-g-synthetic-dev-Records-'))
    token=secrets.token_hex(12)
    dest='project-g-dev-restore-'+token
    require(db.describe_continuous_backups(TableName=name)['ContinuousBackupsDescription']['PointInTimeRecoveryDescription']['PointInTimeRecoveryStatus']=='ENABLED')
    marker={'id':'check-'+token,'status':'RECOVERY_TEST','expires':int(time.time())+86400}
    store.table.put_item(Item=marker,ConditionExpression='attribute_not_exists(id)')
    backup=db.create_backup(TableName=name,BackupName=dest)['BackupDetails']['BackupArn']
    print('Created synthetic backup',dest,flush=True)
    for _ in range(120):
        if db.describe_backup(BackupArn=backup)['BackupDescription']['BackupDetails']['BackupStatus']=='AVAILABLE':break
        time.sleep(5)
    else:raise TimeoutError('backup')
    store.table.delete_item(Key={'id':marker['id']})
    require(not store.get(marker['id']))
    table=db.describe_table(TableName=name)['Table']
    key=table['SSEDescription']['KMSMasterKeyArn']
    db.restore_table_from_backup(TargetTableName=dest,BackupArn=backup,SSESpecificationOverride=dict(Enabled=True,SSEType='KMS',KMSMasterKeyId=key))
    db.get_waiter('table_exists').wait(TableName=dest,WaiterConfig={'Delay':10,'MaxAttempts':180})
    try:
        restored=db.describe_table(TableName=dest)['Table']
        require(restored['SSEDescription']['KMSMasterKeyArn']==key)
        require([i['IndexName'] for i in restored['GlobalSecondaryIndexes']]==['Timeline'])
        require(boto3.resource('dynamodb').Table(dest).get_item(Key={'id':marker['id']},ConsistentRead=True)['Item']==marker)
        print('Restored deleted canary, timeline index and expected KMS encryption',flush=True)
    finally:
        db.delete_table(TableName=dest)
        db.get_waiter('table_not_exists').wait(TableName=dest,WaiterConfig={'Delay':5,'MaxAttempts':120})
    path='recovery/'+token
    original=store.put(path,b'Synthetic stable version')
    changed=store.put(path,b'Synthetic changed version')
    require(original!=changed)
    args=dict(Bucket=store.bucket,Key=path)
    old=store.s3.get_object(**args,VersionId=original)
    require(old['SSEKMSKeyId']==store.key)
    new=store.put(path,old['Body'].read())
    restored=store.s3.get_object(**args)
    require(restored['VersionId']==new and restored['SSEKMSKeyId']==store.key and restored['Body'].read()==b'Synthetic stable version')
    require(store.s3.get_object(**args,VersionId=changed)['Body'].read()==b'Synthetic changed version')
    print('Version rollback passed without removing history',flush=True)
    boto3.client('cloudwatch').put_metric_data(Namespace='ProjectGee/DEV',MetricData=[dict(MetricName='RecoveryPassed',Value=1,Unit='Count')])
    db.delete_backup(BackupArn=backup)
if __name__=='__main__':
    try:run()
    except Exception:
        if boto3.DEFAULT_SESSION and boto3.DEFAULT_SESSION.profile_name=='project-g-dev':
            boto3.client('cloudwatch').put_metric_data(Namespace='ProjectGee/DEV',MetricData=[dict(MetricName='RecoveryFailure',Value=1,Unit='Count')])
        raise
