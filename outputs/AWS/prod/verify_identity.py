"""Read-only deployment checks. Never log credentials, client secrets or user details."""
import boto3

def require(ok, description):
    if not ok:
        raise RuntimeError(description)
    print("PASS",description)

def validate(s):
    require(s.region_name=='ca-central-1' and s.client('sts').get_caller_identity()['Account']=='436001847949','Production account and region')
    stack=s.client('cloudformation').describe_stacks(StackName='project-g-identity-prod')['Stacks'][0]
    require(stack['StackStatus'] in ('CREATE_COMPLETE','UPDATE_COMPLETE') and stack['EnableTerminationProtection'],'Identity stack ready and protected')
    o={v['OutputKey']:v['OutputValue'] for v in stack['Outputs']}
    idp=s.client('cognito-idp')
    pool=idp.describe_user_pool(UserPoolId=o['Pool'])['UserPool']
    require(pool['Name']=='project-g-production' and pool['DeletionProtection']=='ACTIVE','Separate protected pool')
    require(pool['AdminCreateUserConfig']['AllowAdminCreateUserOnly'] and pool['Policies']['PasswordPolicy']['MinimumLength']>=15,'Invite-only creation and password policy')
    cfg=idp.get_user_pool_mfa_config(UserPoolId=o['Pool'])
    require(cfg['MfaConfiguration']=='ON' and cfg['SoftwareTokenMfaConfiguration']['Enabled'],'Mandatory software-token MFA')
    client=idp.describe_user_pool_client(UserPoolId=o['Pool'],ClientId=o['Client'])['UserPoolClient']
    require(client.get('ClientSecret') and client['ExplicitAuthFlows']==['ALLOW_ADMIN_USER_PASSWORD_AUTH'] and client['EnableTokenRevocation'] and client['PreventUserExistenceErrors']=='ENABLED','Confidential server client and revocation')
    ddb=s.client('dynamodb')
    table=ddb.describe_table(TableName=o['SessionTable'])['Table']
    require(table['DeletionProtectionEnabled'] and table['SSEDescription']['Status']=='ENABLED','Session storage encryption and deletion protection')
    require(s.client('kms').get_key_rotation_status(KeyId=table['SSEDescription']['KMSMasterKeyArn'])['KeyRotationEnabled'],'Session key rotation')
    require(ddb.describe_time_to_live(TableName=o['SessionTable'])['TimeToLiveDescription']['TimeToLiveStatus']=='ENABLED','Expired session cleanup')
    require(ddb.describe_continuous_backups(TableName=o['SessionTable'])['ContinuousBackupsDescription']['PointInTimeRecoveryDescription']['PointInTimeRecoveryStatus']=='ENABLED','Point-in-time recovery')

if __name__=='__main__':
    validate(boto3.Session(profile_name='project-g-dev',region_name='ca-central-1'))
