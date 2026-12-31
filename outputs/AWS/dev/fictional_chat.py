"""IAM-only Gee DEV chatbot. The entire prompt vocabulary lives here."""
import json, os, re, time
import boto3
from botocore.config import Config
from botocore.exceptions import ClientError
import sonnet

NAME='project-g-fixture-sonnet-chat'
ARN=f'arn:aws:lambda:{sonnet.REGION}:436001847949:function:{NAME}'
TOPICS={
 'map':('Help me ask for a map at the library.','The fictional library has printed maps at its welcome desk. Write a polite request using the word map.','map'),
 'quiet':('How can I ask for a quieter seat?','In a fictional library, ask to move to a quiet seat. Use the word quiet.','quiet'),
 'book':('Recommend an imaginary book about the sea.','Invent a whimsical book title about the sea and explain the story in one sentence. Include the word sea.','sea')}
SYSTEM=('You are Gee in a fictional library role-play. Answer the example directly in plain English, in one or two short sentences under forty words. '
        'Use only letters, spaces and simple punctuation. No markup, names of people, contact details, URLs or advice about law or health.')
OPTS=Config(connect_timeout=3,read_timeout=24,retries={'total_max_attempts':1},ignore_configured_endpoint_urls=True)
INVOKE=Config(connect_timeout=3,read_timeout=38,retries={'total_max_attempts':1},ignore_configured_endpoint_urls=True)

def valid(row):
    return (row.get('state')=='verified' and row.get('model')==sonnet.PROFILE and
            row.get('quota',0)>=sonnet.LIMIT and row.get('chatVersion')==2)

def checked(topic,text):
    if not isinstance(text,str) or not re.fullmatch(r"""[A-Za-z ,.!?'’“”"—–-]{10,350}""",text):
        raise ValueError('Invalid format')
    if not re.search(r'\b'+TOPICS[topic][2]+r'\b',text,re.I) or re.search(r'[a-z]\.[a-z]',text,re.I):
        raise ValueError('Unrelated response')
    return text

def turn(session,table,event,now):
    if not isinstance(event,dict) or set(event)!={'operation','topic'}:raise ValueError('Invalid request')
    op,key=event['operation'],event['topic']
    if op not in ('chat','activate','status') or key not in TOPICS or (op!='chat' and key!='map'):
        raise ValueError('Invalid topic')
    status=sonnet.readiness(session)
    if status['state']!='ready':return {'state':status['state']}
    row=table.get_item(Key={'pk':sonnet.ACTIVATION},ConsistentRead=True).get('Item',{})
    active=valid(row)
    if op=='status':return {'state':'ready' if active else 'pending'}
    if op=='activate' and active:return {'state':'already'}
    if op=='chat' and not active:return {'state':'pending'}
    try:
        table.put_item(Item=dict(pk='dev#sonnet-probe',untilEpoch=now+61),
                       ConditionExpression='attribute_not_exists(pk) OR untilEpoch <= :now',
                       ExpressionAttributeValues={':now':now})
    except ClientError as exc:
        if exc.response['Error']['Code']=='ConditionalCheckFailedException':return {'state':'cooldown'}
        raise
    question,scenario,_=TOPICS[key]
    response=session.client('bedrock-runtime',config=OPTS).converse(
        modelId=sonnet.PROFILE,system=[dict(text=SYSTEM)],
        messages=[dict(role='user',content=[dict(text=scenario+' '+question)])],
        inferenceConfig={'maxTokens':160})
    blocks=response['output']['message']['content']
    if response['stopReason']!='end_turn' or len(blocks)!=1 or set(blocks[0])!={'text'}:
        raise ValueError('Incomplete response')
    reply=checked(key,blocks[0]['text'].strip())
    return {'state':'answered','topic':key,'model':sonnet.PROFILE,'reply':reply}

def invoke(session,op,key):
    if key not in TOPICS or op not in ('chat','status','activate'):raise ValueError('Invalid request')
    result=session.client('lambda',config=INVOKE).invoke(
        FunctionName=ARN,InvocationType='RequestResponse',Payload=json.dumps(dict(operation=op,topic=key)).encode())
    if result.get('FunctionError') or result['StatusCode']!=200:raise RuntimeError('Chat unavailable')
    data=json.loads(result['Payload'].read())
    state=data['state']
    if state=='answered':
        if op=='status' or data.get('model')!=sonnet.PROFILE or data.get('topic')!=key:
            raise ValueError('Incorrect model or topic')
        return dict(state=state,reply=checked(key,data['reply']))
    if state in ('cooldown','pending','ready','routing','logging'):return dict(state=state)
    raise ValueError('Invalid result')

def handler(event,context):
    if context.invoked_function_arn!=ARN or os.environ['AWS_REGION']!=sonnet.REGION:raise RuntimeError('Wrong environment')
    session=boto3.Session(region_name=sonnet.REGION)
    table=session.resource('dynamodb',config=sonnet.OPTIONS).Table(os.environ['TABLE'])
    try:
        result=turn(session,table,event,int(time.time()))
    except Exception as exc:
        code=exc.response['Error']['Code'] if isinstance(exc,ClientError) else type(exc).__name__
        print(json.dumps(dict(action='fictional-chat',error=code)))
        raise RuntimeError('DEV chat blocked') from None
    print(json.dumps(dict(action='fictional-chat',state=result['state'])))
    return result
