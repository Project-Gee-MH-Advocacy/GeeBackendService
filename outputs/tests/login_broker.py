"""Offline CI double for the IAM boundary. Exercise the generated worker and Moto table."""
from pathlib import Path
import sys,uuid,json,secrets,textwrap,boto3,base64,hashlib,hmac,time
from moto import mock_aws
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/dev'))
import identity

class Provider:
    def __init__(self):
        self.users={}
    def admin_get_user(self,Username,**kwargs):
        u=self.users[Username]
        return dict(Enabled=True,UserStatus='CONFIRMED',UserAttributes=[dict(Name='sub',Value=u['sub'])])
    def admin_initiate_auth(self,AuthParameters,**kwargs):
        name=AuthParameters['USERNAME']
        u=self.users[name]
        if u['password']!=AuthParameters['PASSWORD']:raise ValueError()
        return dict(ChallengeName='SOFTWARE_TOKEN_MFA' if 'secret' in u else 'NEW_PASSWORD_REQUIRED',Session=name)
    def associate_software_token(self,Session):
        key=base64.b32encode(secrets.token_bytes(20)).decode()
        self.users[Session]['secret']=key
        return dict(SecretCode=key,Session=Session)
    def code(self,name,value):
        key=base64.b32decode(self.users[name]['secret'])
        for n in [int(time.time()//30),int(time.time()//30)-1]:
            h=hmac.digest(key,n.to_bytes(8,'big'),hashlib.sha1)
            offset=h[-1]&15
            if (int.from_bytes(h[offset:offset+4],'big')&0x7fffffff)%1000000==int(value):return
        raise ValueError()
    def verify_software_token(self,Session,UserCode):
        self.code(Session,UserCode)
        return dict(Status='SUCCESS',Session=Session)
    def admin_respond_to_auth_challenge(self,Session,ChallengeResponses,ChallengeName,**kwargs):
        if ChallengeName=='NEW_PASSWORD_REQUIRED':
            self.users[Session]['password']=ChallengeResponses['NEW_PASSWORD']
            return dict(ChallengeName='MFA_SETUP',Session=Session)
        if ChallengeName=='SOFTWARE_TOKEN_MFA':self.code(Session,ChallengeResponses['SOFTWARE_TOKEN_MFA_CODE'])
        return dict(AuthenticationResult={'AccessToken':'synthetic'})

@mock_aws
def main():
    worker={}
    code=identity.build().split('ZipFile: |\n')[1].split('  Sessions:\n')[0]
    exec(compile(textwrap.dedent(code),'identity-dev.py','exec'),worker)
    t=boto3.resource('dynamodb',region_name='ca-central-1').create_table(TableName='SyntheticSessions',
        KeySchema=[dict(AttributeName='pk',KeyType='HASH')],AttributeDefinitions=[dict(AttributeName='pk',AttributeType='S')],BillingMode='PAY_PER_REQUEST')
    idp=Provider()
    offset=0
    auth=worker['MemberAuth'](idp,t,'synthetic','client','secret',clock=lambda:time.time()+offset)
    host='127.0.0.1:47921'
    for line in sys.stdin:
        r=json.loads(line)
        if r['op']=='create':
            out=str(uuid.uuid4())
            idp.users[r['username']]=dict(password=r['password'],sub=out)
            t.put_item(Item=dict(pk='grant#'+out,role=r['role'],active=True,verified=True,version=1))
        elif r['op']=='revoke':
            t.delete_item(Key={'pk':'grant#'+r['sub']})
            out=True
        elif r['op']=='answers':
            if 'keys' in r:keys=r['keys']
            out=keys
        elif r['op']=='invoke':
            if r['path']=='/logout':offset+=61
            event=dict(rawPath=r['path'],headers={'origin':'https://'+host,'content-type':'application/x-www-form-urlencoded'},
                requestContext={'domainName':host,'http':{'method':'POST','sourceIp':'127.0.0.1'}},
                cookies=r['cookies'],body=r['body'])
            result=worker['dispatch'](event,auth)
            out=dict(status=result['statusCode'],body=json.loads(result['body']),cookies=result['cookies'],requestId=str(uuid.uuid4()))
        else:raise ValueError()
        print(json.dumps({'result':out}),flush=True)
main()
