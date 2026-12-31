"""Opt-in AWS integration. Uses a new synthetic pool, never an existing one."""
import sys, time, secrets, boto3, pyotp, os
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS'/'prod'))
from member_auth import MemberAuth, Denied, ROLES

def run():
    s=boto3.Session(profile_name='project-g-dev',region_name='ca-central-1')
    if s.client('sts').get_caller_identity()['Account']!='436001847949':raise RuntimeError('account')
    idp=s.client('cognito-idp')
    name='project-g-synthetic-login-'+secrets.token_hex(5)
    t=s.resource('dynamodb').create_table(TableName=name,KeySchema=[dict(AttributeName='pk',KeyType='HASH')],
      AttributeDefinitions=[dict(AttributeName='pk',AttributeType='S')],BillingMode='PAY_PER_REQUEST',
      SSESpecification=dict(Enabled=True,SSEType='KMS'),Tags=[dict(Key='Environment',Value='DEV')])
    pool=None
    try:
        t.wait_until_exists()
        pool=idp.create_user_pool(PoolName=name,AdminCreateUserConfig=dict(AllowAdminCreateUserOnly=True),
            UsernameConfiguration=dict(CaseSensitive=False),
            Policies=dict(PasswordPolicy=dict(MinimumLength=15,RequireSymbols=True,RequireNumbers=True,
                RequireUppercase=True,RequireLowercase=True,TemporaryPasswordValidityDays=1)),
            Schema=[dict(Name='email',AttributeDataType='String',Required=True,Mutable=True)],
            UserPoolTags={'Environment':'DEV'})['UserPool']['Id']
        idp.set_user_pool_mfa_config(UserPoolId=pool,MfaConfiguration='ON',SoftwareTokenMfaConfiguration=dict(Enabled=True))
        c=idp.create_user_pool_client(UserPoolId=pool,ClientName=name,GenerateSecret=True,
            ExplicitAuthFlows=['ALLOW_ADMIN_USER_PASSWORD_AUTH'],EnableTokenRevocation=True,
            PreventUserExistenceErrors='ENABLED',ReadAttributes=['email','email_verified'],WriteAttributes=['email'])['UserPoolClient']
        auth=MemberAuth(idp,t,pool,c['ClientId'],c['ClientSecret'])
        users=[]
        for i,role in enumerate(sorted(ROLES)):
            username='synthetic'+str(i)
            initial,new=['Aa5!'+secrets.token_urlsafe(22) for _ in range(2)]
            user=idp.admin_create_user(UserPoolId=pool,Username=username,TemporaryPassword=initial,MessageAction='SUPPRESS',
                 UserAttributes=[dict(Name='email',Value=username+'@example.invalid')])['User']
            sub=next(a['Value'] for a in user['Attributes'] if a['Name']=='sub')
            grant=dict(pk='grant#'+sub,role=role,active=True,verified=True,version=1)
            t.put_item(Item=grant)
            challenge=auth.begin(username,initial,role)
            assert challenge['challenge']=='NEW_PASSWORD_REQUIRED'
            setup=auth.answer(challenge['handle'],new)
            assert setup['challenge']=='MFA_SETUP'
            otp=pyotp.TOTP(setup['setupKey'])
            session=auth.answer(setup['handle'],otp.now())['session']
            assert auth.check(session,True)['role']==role
            auth.logout(session)
            try:auth.check(session)
            except Denied:pass
            else:raise AssertionError('logout')
            users.append((username,new,role,otp,grant))
            print(role,'first sign-in, MFA and logout passed',flush=True)
        time.sleep(31)
        for username,new,role,otp,grant in users:
            challenge=auth.begin(username,new,role)
            assert challenge['challenge']=='SOFTWARE_TOKEN_MFA'
            session=auth.answer(challenge['handle'],otp.now())['session']
            assert auth.check(session)['role']==role
            t.put_item(Item={**grant,'active':False,'version':2})
            try:auth.check(session)
            except Denied:pass
            else:raise AssertionError('revoke')
            print(role,'returning sign-in and revocation passed',flush=True)
    finally:
        try:
            if pool:idp.delete_user_pool(UserPoolId=pool)
        finally:
            t.delete()
            t.wait_until_not_exists()
            print('Synthetic environment cleaned up',flush=True)
if __name__=='__main__':run()
