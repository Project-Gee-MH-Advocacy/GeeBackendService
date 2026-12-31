"""Canada-only scheduled DEV activation. No caller-controlled inference or recipients."""
import os
import boto3
import sonnet,fictional_chat
from botocore.config import Config
from botocore.exceptions import ClientError
import json,time

NAME='project-g-fixture-sonnet-watch'
ACCOUNT='436001847949'
REGION='ca-central-1'
OPTIONS=Config(connect_timeout=3,read_timeout=20,retries={'total_max_attempts':1},ignore_configured_endpoint_urls=True)
KEY={'pk':sonnet.ACTIVATION}
def progress(session,table,at):
    row=table.get_item(Key=KEY,ConsistentRead=True).get('Item',{})
    if fictional_chat.valid(row):return 'verified'
    status=sonnet.readiness(session)
    if status['state']=='pending':return 'pending'
    if status['state']!='ready':raise ValueError('Readiness blocked')
    response=fictional_chat.invoke(session,'activate','map')
    if response['state'] in ('pending','cooldown'):return response['state']
    if response['state']!='answered':raise ValueError('Chat not ready')
    table.put_item(Item=dict(**KEY,chatVersion=2,state='verified',model=sonnet.PROFILE,verifiedAt=at,
                             quota=int(status['quota'])),ConditionExpression='attribute_not_exists(pk) OR #s <> :verified',
                   ExpressionAttributeNames={'#s':'state'},ExpressionAttributeValues={':verified':'verified'})
    return 'verified'

def notify(session,table,kind):
    marker='notice_'+kind
    if table.get_item(Key=KEY,ConsistentRead=True).get('Item',{}).get(marker):return
    addr=os.environ['OWNER']
    mail=session.client('sesv2',config=OPTIONS)
    identity=mail.get_email_identity(EmailIdentity=addr)
    if (not identity.get('VerifiedForSendingStatus') or
        {'Key':'ProjectGee','Value':'SoleDevMailbox'} not in identity.get('Tags',[])):
        raise ValueError('Unavailable DEV mailbox')
    if kind=='verified':
        title='Sonnet is ready in Gee Chat DEV'
        body=('The DEV chatbot generated a verified fictional reply using Sonnet in Canada. '
              'Open Gee Chat DEV.command on the project Mac, choose Sonnet and pick a library example. Allow a minute between turns. '
              'Only fixed fictional prompts use Sonnet. Production is unchanged.')
    else:
        title='DEV Sonnet check needs attention'
        body=('The AWS check could not complete. Automatic checks will continue every 30 minutes. '
              'Review the project-g-fixture-sonnet-watch log group in Canada Central. No action was taken in production.')
    mail.send_email(FromEmailAddress=addr,Destination={'ToAddresses':[addr]},Content={'Simple':{
        'Subject':{'Data':'Project Gee | '+title},'Body':{'Text':{'Data':body}}}})
    table.update_item(Key=KEY,UpdateExpression='SET '+marker+' = :ok',ExpressionAttributeValues={':ok':True})

def run(session,table):
    try:
        status=progress(session,table,int(time.time()))
    except Exception as exc:
        failure(exc)
        notify(session,table,'blocked')
        raise
    if status=='verified':
        notify(session,table,'verified')
        session.client('events',config=OPTIONS).disable_rule(Name=NAME)
    return status

def failure(exc):
    code=exc.response['Error']['Code'] if isinstance(exc,ClientError) else type(exc).__name__
    print(json.dumps(dict(action='sonnet-dev',error=code,operation=getattr(exc,'operation_name','internal'))))

def handler(event,context):
    if context.invoked_function_arn!=f'arn:aws:lambda:{REGION}:{ACCOUNT}:function:{NAME}' or os.environ['AWS_REGION']!=REGION:
        raise RuntimeError('Wrong environment')
    if event not in ({'operation':'check-dev-quota'},{'operation':'preflight'}):raise RuntimeError('Invalid operation')
    session=boto3.Session(region_name=REGION)
    table=session.resource('dynamodb',config=OPTIONS).Table(os.environ['TABLE'])
    try:
        if event['operation']=='preflight':
            table.get_item(Key=KEY,ConsistentRead=True)
            result=sonnet.readiness(session)
            session.client('bedrock',config=OPTIONS).get_model_invocation_logging_configuration()
            mail=session.client('sesv2',config=OPTIONS).get_email_identity(EmailIdentity=os.environ['OWNER'])
            return dict(state=result['state'],quota=result.get('quota'),mail=bool(mail['VerifiedForSendingStatus']))
        state=run(session,table)
    except Exception as exc:
        failure(exc)
        raise RuntimeError('DEV activation deferred') from None
    print(json.dumps(dict(action='sonnet-dev',state=state)))
    return {'state':state}
