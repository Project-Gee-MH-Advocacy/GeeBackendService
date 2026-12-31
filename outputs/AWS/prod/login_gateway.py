"""API Gateway v2 handler. Staged without a public integration until release."""
import os,json,time,hashlib,base64,re
from http.cookies import SimpleCookie
from urllib.parse import parse_qs
import boto3
from botocore.exceptions import ClientError
from member_auth import MemberAuth,Denied,require,ROLES

ROOTS={'gabrielisntcrazy.com','www.gabrielisntcrazy.com'}
COOKIE='__Host-gee'
STEP='__Host-gee-step'
PATHS={'/sign-in','/admin','/challenge','/session','/logout'}
def cookie(name,value,seconds):
    return f'{name}={value}; Path=/; Max-Age={seconds}; HttpOnly; Secure; SameSite=Strict'

def respond(status,data,cookies=()):
    return dict(statusCode=status,headers={'Content-Type':'application/json','Cache-Control':'no-store',
        'X-Content-Type-Options':'nosniff','Content-Security-Policy':"default-src 'none'; frame-ancestors 'none'",
        'Strict-Transport-Security':'max-age=31536000'},cookies=list(cookies),body=json.dumps(data))

def limit(auth,source):
    minute=int(auth.clock())//60
    pk='limit#'+hashlib.sha256(f'{minute}|{source}'.encode()).hexdigest()
    result=auth.table.update_item(Key={'pk':pk},UpdateExpression='SET expires=:ttl ADD attempts :one',
        ExpressionAttributeValues={':ttl':(minute+2)*60,':one':1},ReturnValues='UPDATED_NEW')
    return result['Attributes']['attempts']<=12

def process(event,auth):
    ctx=event['requestContext']
    host=ctx['domainName']
    headers=event['headers']
    path=event['rawPath']
    require(host in ROOTS and path in PATHS and ctx['http']['method']=='POST')
    require(headers.get('origin')=='https://'+host and headers.get('content-type','').split(';')[0]=='application/x-www-form-urlencoded')
    parsed=SimpleCookie()
    for part in event.get('cookies',[]):parsed.load(part)
    raw=event.get('body','')
    require(len(raw)<=4096)
    if event.get('isBase64Encoded'):raw=base64.b64decode(raw,validate=True).decode()
    fields=parse_qs(raw,strict_parsing=True,keep_blank_values=True,max_num_fields=3,errors='strict')
    require(all(len(v)==1 for v in fields.values()))
    fields={k:v[0] for k,v in fields.items()}
    if path in ('/session','/logout'):
        require(not fields and COOKIE in parsed)
        token=parsed[COOKIE].value
        if path=='/session':
            return respond(200,{'role':auth.check(token)['role']})
        auth.logout(token)
        return respond(200,{},[cookie(COOKIE,'',0),cookie(STEP,'',0)])
    if not limit(auth,ctx['http']['sourceIp']):return respond(429,{'error':'Try again later.'})
    if path=='/challenge':
        require(set(fields)=={'value'} and STEP in parsed)
        result=auth.answer(parsed[STEP].value,fields['value'])
    else:
        role='admin' if path=='/admin' else fields.pop('role','')
        require(role in ROLES and (path=='/admin')==(role=='admin'))
        require(set(fields)=={'username','password'} and re.fullmatch('[a-zA-Z0-9._-]{3,32}',fields['username']))
        result=auth.begin(fields['username'],fields['password'],role)
    if 'session' in result:
        if COOKIE in parsed:auth.logout(parsed[COOKIE].value)
        return respond(200,{'signedIn':True},[cookie(STEP,'',0),cookie(COOKIE,result['session'],28800)])
    handle=result.pop('handle')
    return respond(200,result,[cookie(STEP,handle,180)])

def dispatch(event,auth):
    try:
        return process(event,auth)
    except (Denied,KeyError,ValueError,TypeError):
        return respond(403,{'error':'Access denied.'})
    except ClientError as e:
        if e.response['Error']['Code'] in ('NotAuthorizedException','UserNotFoundException','CodeMismatchException',
            'InvalidPasswordException','ExpiredCodeException','EnableSoftwareTokenMFAException','InvalidParameterException',
            'UserNotConfirmedException','ConditionalCheckFailedException'):
            return respond(403,{'error':'Access denied.'})
        return respond(503,{'error':'Please try again later.'})

def handler(event,context):
    try:
        client=boto3.client('cognito-idp')
        pool,app=os.environ['POOL'],os.environ['CLIENT']
        secret=client.describe_user_pool_client(UserPoolId=pool,ClientId=app)['UserPoolClient']['ClientSecret']
        auth=MemberAuth(client,boto3.resource('dynamodb').Table(os.environ['TABLE']),pool,app,secret)
        result=dispatch(event,auth)
    except Exception:
        result=respond(503,{'error':'Please try again later.'})
    path=event.get('rawPath','')
    print(json.dumps({'action':path if path in PATHS else 'unknown','id':context.aws_request_id,
                      'time':int(time.time()),'status':result['statusCode']}))
    return result
