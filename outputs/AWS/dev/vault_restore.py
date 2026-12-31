"""Opt-in restore drill for a DEV AWS Backup recovery point. Never modify the source."""
import json,time,boto3,secrets,sys
from integration import configure
from pipeline import require,FIXTURES

def run(job_id):
    store=configure()
    backup=boto3.client('backup')
    vault='project-gee-synthetic-dev'
    job=backup.describe_backup_job(BackupJobId=job_id)
    require(job['ResourceArn']==store.table.table_arn and job['State']=='COMPLETED' and job['BackupVaultName']==vault)
    point=job['RecoveryPointArn']
    vault_key=backup.describe_recovery_point(BackupVaultName=vault,RecoveryPointArn=point)['EncryptionKeyArn']
    meta=backup.get_recovery_point_restore_metadata(BackupVaultName=vault,RecoveryPointArn=point)['RestoreMetadata']
    require(meta['originalTableName']==store.table.name and meta['encryptionType']=='KMS')
    db=boto3.client('dynamodb')
    key=db.describe_table(TableName=store.table.name)['Table']['SSEDescription']['KMSMasterKeyArn']
    require(meta['kmsMasterKeyArn']==key)
    target='project-gee-dev-drill-'+secrets.token_hex(9)
    arn='arn:aws:dynamodb:ca-central-1:436001847949:table/'+target
    print('Isolated restore',target,flush=True)
    iam=boto3.client('iam')
    policy=dict(Version='2012-10-17',Statement=[
      dict(Effect='Allow',Action=['dynamodb:RestoreTableFromAwsBackup','dynamodb:DescribeTable'],Resource=arn),
      dict(Effect='Allow',Action=['kms:DescribeKey','kms:Decrypt','kms:GenerateDataKey','kms:Encrypt','kms:ReEncryptFrom','kms:ReEncryptTo','kms:GenerateDataKeyWithoutPlaintext'],Resource=[key,vault_key]),
      dict(Effect='Allow',Action='kms:CreateGrant',Resource=[key,vault_key],Condition={'Bool':{'kms:GrantIsForAWSResource':'true'}})])
    trust=dict(Version='2012-10-17',Statement=[dict(Effect='Allow',Principal={'Service':'backup.amazonaws.com'},Action='sts:AssumeRole',Condition={'StringEquals':{'aws:SourceAccount':'436001847949'}})])
    role=iam.create_role(RoleName=target,AssumeRolePolicyDocument=json.dumps(trust),Tags=[dict(Key='Environment',Value='DEV')])['Role']
    try:
        iam.put_role_policy(RoleName=target,PolicyName='RestoreOneTable',PolicyDocument=json.dumps(policy))
        time.sleep(18)
        meta={k:meta[k] for k in ['encryptionType','kmsMasterKeyArn']}
        meta['targetTableName']=target
        op=backup.start_restore_job(RecoveryPointArn=point,IamRoleArn=role['Arn'],Metadata=meta,ResourceType='DynamoDB')['RestoreJobId']
        print('Restore job',op,flush=True)
        for _ in range(180):
            status=backup.describe_restore_job(RestoreJobId=op)
            if status['Status']=='COMPLETED':break
            if status['Status'] in ('ABORTED','FAILED'):raise RuntimeError(status.get('StatusMessage'))
            time.sleep(10)
        else:raise TimeoutError(op)
        require(status['CreatedResourceArn']==arn)
        info=db.describe_table(TableName=target)['Table']
        require(info['SSEDescription']['KMSMasterKeyArn']==key and info['TableStatus']=='ACTIVE')
        require(any(x['IndexName']=='Timeline' for x in info['GlobalSecondaryIndexes']))
        rows=[];params=dict(ConsistentRead=True)
        table=boto3.resource('dynamodb').Table(target)
        while True:
            data=table.scan(**params);rows.extend(data['Items'])
            if not data.get('LastEvaluatedKey'):break
            params['ExclusiveStartKey']=data['LastEvaluatedKey']
        approved=[r for r in rows if r.get('timeline')=='approved' and r.get('snapshot')]
        print('Recovered',len(rows),'rows, including',len(approved),'approved synthetic records',flush=True)
        require(approved)
        for r in approved:
            require(r['sha'] in FIXTURES and len(r['id'])==8)
            obj=store.s3.get_object(Bucket=store.bucket,Key=r['snapshot'],VersionId=r['snapshotVersion'])
            require(obj['SSEKMSKeyId']==store.key)
            saved=json.load(obj['Body'])
            require(saved['id']==r['id'] and saved['seq']==r['seq'] and saved['pageUIDs']==r['pageUIDs'])
        print('Validated vault snapshot, index, encryption, object versions and page IDs',flush=True)
    finally:
        try:
            info=db.describe_table(TableName=target)['Table']
            if info['TableArn']==arn and info['TableStatus']=='ACTIVE':
                db.delete_table(TableName=target)
        except db.exceptions.ResourceNotFoundException:pass
        finally:
            try:iam.delete_role_policy(RoleName=target,PolicyName='RestoreOneTable')
            except iam.exceptions.NoSuchEntityException:pass
            iam.delete_role(RoleName=target)
if __name__=='__main__':run(sys.argv[1])
