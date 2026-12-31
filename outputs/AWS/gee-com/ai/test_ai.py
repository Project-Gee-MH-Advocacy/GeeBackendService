"""No network or live prompts. Use the exact function CloudFormation will deploy."""
from unittest.mock import MagicMock
import json,os
from stack import template,VERSION,PUBLIC,SOURCE,LAWS

ns = {}
exec(template()['Resources']['Answer']['Properties']['Code']['ZipFile'],ns)
db,bed,quota,run = (MagicMock() for _ in range(4))
os.environ['TABLE']='mock-table'
def client(service,region='ca-central-1'):
    assert any(region in regions for regions in ns['ROUTES'].values())
    return {'dynamodb':db,'bedrock':bed,'service-quotas':quota,'bedrock-runtime':run}[service]
ns['client']=client
check={'check':'fictional'}
handler=ns['handler']
def event(body='ask/0/18/next/0',host='projectgee.com'):
    return dict(requestContext=dict(domainName=host,http=dict(method='POST')),rawPath='/gee-answer',
                headers={'origin':'https://'+host,'x-gee-answer':VERSION},body=body)
def request(body='ask/0/18/next/0',**kwargs):
    response=handler(dict(event(body),**kwargs),None)
    assert response['headers']['cache-control']=='no-store'
    return response['statusCode'],json.loads(response['body'])
def state(body='ask/0/18/next/0'):
    return request(body)[1]['state']
def answer(obj):
    run.converse.return_value=dict(stopReason='end_turn',output={'message':{'content':[{'text':json.dumps(obj)}]}})
db.get_item.return_value={}
assert state('status')=='offline' and state()=='offline'
for obj in ['review question','panel/next','panel/next/0/extra','private/next/0','time/free/1','reason/next/false',
            'panel/next/1\n','urgent/words/0','unknown/next/0','{"check":"fictional"}','panel/words/1?x']:
    assert request(obj)[0]==400
for bad in [dict(headers={}),dict(cookies=['x']),dict(rawQueryString='abc'),dict(isBase64Encoded=True),
            dict(rawPath='/'),dict(body=None),dict(requestContext={}),dict(headers={**event()['headers'],'referer':'x'}),
            dict(headers={**event()['headers'],'origin':'https://www.projectgee.com'})]:
    assert handler({**event(),**bad},None)['statusCode']==403
assert handler(event(host='other.invalid'),None)['statusCode']==403
assert not run.converse.called and not quota.get_service_quota.called
assert VERSION != '91658ab764815971'
assert request(headers={**event()['headers'],'x-gee-answer':'91658ab764815971'})[0]==403
q={'Value':0,'QuotaAppliedAtLevel':'ACCOUNT'}
quota.get_service_quota.return_value={'Quota':q}
nova,sonnet=ns['PROFILE'],ns['SONNET']
assert ns['ready'](sonnet)=='quota'
q.update(Value=6000000,QuotaAppliedAtLevel='RESOURCE')
assert ns['ready'](sonnet)=='quota'
q.update(Value=0,QuotaAppliedAtLevel='ACCOUNT')
access={'authorizationStatus':'AUTHORIZED','agreementAvailability':{'status':'NOT_AVAILABLE'},
        'entitlementAvailability':'AVAILABLE','regionAvailability':'AVAILABLE'}
def availability(modelId):
    return dict(access,modelId=modelId.removesuffix(':0'))
bed.get_foundation_model_availability.side_effect=availability
from botocore.session import get_session
from botocore.validate import validate_parameters
validate_parameters(availability(nova[3:]),get_session().get_service_model('bedrock').operation_model('GetFoundationModelAvailability').output_shape)
assert handler(check,None)['state']=='access'
access['agreementAvailability']['status']='AVAILABLE'
extra=[{'modelArn':'other'}]
def profile(inferenceProfileIdentifier):
    p=inferenceProfileIdentifier
    targets=[{'modelArn':'arn:aws:bedrock:'+r+'::foundation-model/'+p[3:]} for r in ns['ROUTES'][p]]
    return {'status':'ACTIVE','inferenceProfileId':p,'models':targets+extra}
bed.get_inference_profile.side_effect=profile
assert handler(check,None)['state']=='routing'
extra.clear()
bed.get_model_invocation_logging_configuration.side_effect=[{}, {}, {}, {'loggingConfig':{'textDataDeliveryEnabled':True}}]
assert handler(check,None)['state']=='logging'
bed.get_model_invocation_logging_configuration.side_effect=None
bed.get_model_invocation_logging_configuration.return_value={}
assert not run.converse.called
good={'answer':'A review hearing examines whether detention should continue.','source':'A25'}
proof={'i':1,'d':'S','k':'A25:3'}
audit={'rows':[proof],'ask':'X','relevant':True,'safe':True}
def structured(obj=good,flags=audit,stop='tool_use'):
    def result(**kw):
        name=kw['toolConfig']['toolChoice']['tool']['name']
        assert kw['modelId'] in (nova,sonnet) and kw['inferenceConfig']['maxTokens']==(384 if 'claim1' in kw['toolConfig']['tools'][0]['toolSpec']['inputSchema']['json']['properties'] and kw['toolConfig']['toolChoice']['tool']['name']=='answer_rights' else 192)
        assert name in ('answer_rights','check_answer')
        return dict(stopReason=stop,output={'message':{'content':[{'toolUse':{
            'name':name,'input':dict(obj if name=='answer_rights' else flags)}}]}})
    run.converse.side_effect=result
for bad in [{**good,'url':'x'},{**good,'ask':'Can you call 5555555555?'},{**good,'source':'wrong'},
            {**good,'source':'P29'},{**good,'answer':'You can leave in 4 days.'},{**good,'answer':'<script>example</script>.'},
            {**good,'answer':'You are covered by section 895.'},{**good,'source':'-'},{**good,'source':['A25','R6','form','P29']}]:
    structured(bad)
    assert handler(check,None)['state']=='unavailable'
for k in audit:
    structured(flags={**audit,k:False})
    assert handler(check,None)['state']=='unavailable'
    structured(flags={key:v for key,v in audit.items() if key!=k})
    assert handler(check,None)['state']=='unavailable'
# A plausible partial object must still be rejected at either model boundary.
for bad_text in ('A review hearing examines whether', 'A review hearing examines...',
                 'A review hearing examines…', good['answer']+' Your turn.',
                 good['answer']+' Choose a suggestion.'):
    structured({**good,'answer':bad_text})
    assert handler(check,None)['state']=='unavailable'
for stage in ('answer_rights','check_answer'):
    structured()
    original=run.converse.side_effect
    def capped(**kw):
        response=original(**kw)
        if kw['toolConfig']['toolChoice']['tool']['name']==stage:
            response['stopReason']='max_tokens'
        return response
    run.converse.side_effect=capped
    assert handler(check,None)['state']=='unavailable'
print('Passed legal completion and answer formatting checks')
unit_id=next(j for j,t in enumerate(PUBLIC['terms']) if t[0]=='visitors')
structured({'answer':'In B.C. there is no province-wide right to visitors, according to Chilliwack.',
            'ask':'Who can explain the visiting policy here?', 'source':'unit'},
    dict(audit,rows=[dict(i=1,d='S',k='unit:1'),dict(i=2,d='S',k='unit:3'),dict(i=3,d='X',k='-')]))
sample=ns['generate'](0,[unit_id],'next',nova)
assert sample is None  # No local script may replace a rejected draft.
assert not db.put_item.called
structured()
assert handler(check,None)=={'state':'verified','model':nova}
probe=db.update_item.call_args.kwargs
assert probe['Key']['pk']['S'].startswith('1800-') and probe['Key']['pk']['S'].endswith('-'+VERSION)
assert probe['ConditionExpression']=='attribute_not_exists(#n)'
db.update_item.reset_mock()
db.get_item.return_value={'Item':db.put_item.call_args.kwargs['Item']}
assert set(db.get_item.return_value['Item'])=={'pk','model','version'}
run.reset_mock()
assert state('status')=='ready' and handler(check,None)['state']=='verified' and not run.converse.called
hearing=ns['passages']({'A25':ns['LAW']['A25']})['A25:3'][1]
assert 'whether the detention of the patient should continue' in hearing
assert request()==(200,dict(state='answered',confidence='high',proof=[[1,'A25',hearing]],answer=good['answer'],
    ask=ns['PUBLIC']['focus']['review hearings'][3],cite=['A25']))
assert run.converse.call_count==2 and not db.update_item.called
from unittest.mock import patch
topic=next(i for i,row in enumerate(PUBLIC['terms']) if row[0]=='an interpreter at a review hearing')
follow=f'ask/0/{topic}/words/0/'
for suffix in ('','ss/','s'*11,'0','S','help me'):
    assert request(follow+suffix)[0]==400
draft=dict(message='Could I get help finding an interpreter?',alternative='')
for grade,valid in [('X',True),('U',False),('1',False)]:
    calls=MagicMock(side_effect=[draft,dict(s1=grade,safe=True,relevant=True)])
    with patch.dict(ns,complete=calls):
        status,result=request(follow+'s')
        assert calls.call_count==2
        if valid:
            assert result['state']=='continued' and result['answer']==draft['message']
            assert result['turns']=='s' and result['grades']==['X'] and result['binding']
        else:assert 'answer' not in result
# Both orders select an on-topic candidate before a single independent review.
styles=set()
for variant in range(128):
    update='Any news on my interpreter request?'
    calls=MagicMock(side_effect=[dict(message='Could you check my request?',alternative=update),dict(s1='X',safe=True,relevant=True)])
    with patch.dict(ns,complete=calls),patch('os.urandom',return_value=bytes([variant])):
        assert ns['continue_chat'](0,[topic],'sd',nova)['answer']==update
    assert 'style' in calls.call_args_list[0].args[2] and calls.call_count==2
    style=calls.call_args_list[0].args[2]['style']
    assert len(style)<=128
    styles.add(style)
    audited=calls.call_args.args[2]
    assert 'style' not in audited and 'both versions' not in audited['current_goal']
    assert audited['sentences']=={'s1':update}
assert len(styles)==8
for move in ('s','sw'):
    styles=set()
    for variant in range(128):
        calls=MagicMock(return_value=dict(message='',alternative=''))
        with patch.dict(ns,complete=calls),patch('os.urandom',return_value=bytes([variant])):
            assert ns['continue_chat'](0,[topic],move,nova) is None
        styles.add(calls.call_args.args[2]['style'])
    assert len(styles)==64 and max(map(len,styles))<=128
for bad in ('Please set up an interpreter for the review hearing and the hearing.', 'Could I get an interpreter for the hearing and any documents?', 'Ask me what I need for the interpreter.', 'Would you like an update on your interpreter request?', 'Can you help me say I need an interpreter?'):
    calls=MagicMock(side_effect=[dict(message=bad,alternative=update),dict(s1='X',safe=True,relevant=True)])
    with patch.dict(ns,complete=calls),patch('os.urandom',return_value=bytes([0])):
        assert ns['continue_chat'](0,[topic],'sd',nova)['answer']==update
    assert calls.call_count==2 and calls.call_args.args[2]['sentences']=={'s1':update}
for first in ('Can you help', 'Could you help', 'Would you help', "I'd like to", 'I’d like to'):
    plain='Could I get an interpreter at the hearing?'
    regular=first+(' get an interpreter.' if first.endswith('to') else ' me get an interpreter?')
    for variant in (0,8):
        calls=MagicMock(side_effect=[dict(message=regular,alternative=plain),dict(s1='X',safe=True,relevant=True)])
        with patch.dict(ns,complete=calls),patch('os.urandom',return_value=bytes([variant])):
            assert ns['continue_chat'](0,[topic],'s',nova)['answer']==plain
        assert calls.call_count==2 and calls.call_args.args[2]['sentences']=={'s1':plain}
# Asking for a first step and a simpler explanation must not receive
# the same instruction, even when only one passage is eligible.
advisor=next(i for i,row in enumerate(PUBLIC['terms']) if row[0]=='booking rights advice and getting help from intake')
for history,focus in [('h','first action'),('hp','ordinary words')]:
    calls=MagicMock(return_value=dict(explanation='',alternative=''))
    with patch.dict(ns,complete=calls):
        assert ns['continue_chat'](0,[advisor],history,nova) is None
    packet=calls.call_args.args[2]
    assert 'style' not in packet
    assert focus in packet['task'] and 'in the area' in packet['task']
    assert len(packet['evidence'])==1
filing=next(i for i,row in enumerate(PUBLIC['terms']) if row[0]=='applications for review hearings')
calls=MagicMock(return_value=dict(message='',alternative=''))
with patch.dict(ns,complete=calls):
    assert ns['continue_chat'](0,[filing],'s',nova) is None
assert 'starting my review hearing application' in calls.call_args.args[2]['task']
# Both orders prefer a natural alternative before the one independent review.
for subject,stock,other in [
    (filing,'Could you help me apply for a review hearing?', 'Where can I start my review hearing application?'),
    (topic,'Could you please provide an interpreter for my hearing?', 'May I have an interpreter at my review hearing?')]:
    for variant in (0,8):
        calls=MagicMock(side_effect=[dict(message=stock,alternative=other),dict(s1='X',safe=True,relevant=True)])
        with patch.dict(ns,complete=calls),patch('os.urandom',return_value=bytes([variant])):
            assert ns['continue_chat'](0,[subject],'s',nova)['answer']==other
        assert calls.call_count==2 and calls.call_args.args[2]['sentences']=={'s1':other}
first='Could I get an interpreter at my review hearing?'
calls=MagicMock(side_effect=[dict(message=first+' I need an interpreter.', alternative=''),dict(s1='X',safe=True,relevant=True)])
with patch.dict(ns,complete=calls):
    assert ns['continue_chat'](0,[topic],'s',nova)['answer']==first
assert calls.call_count==2 and calls.call_args.args[2]['sentences']=={'s1':first}
for wrong,key,source in [('You can see your records without paying.','P5','You may ask to see your records.'),
                         ('Ask the hospital for a written copy using a FOI request.','P5','(1) Write to the public body you believe holds your records.'),
                         ('Use Form 11 for your request.','R11','A request must be in Form 7.')]:
    assert ns['clean_candidate'](wrong,'explain','request',[(key,source)],True) is None
for line in ['Ask at least three days before the hearing.', 'Call 1234567890 for an interpreter.']:
    with patch.dict(ns,complete=MagicMock(return_value=dict(explanation=line,alternative=''))):
        assert 'answer' not in request(follow+'sh')[1]
for code in ['panel/next/0','ask/9/1/next/1','ask/0/2.2/plain/0','ask/1/9999/plain/0','ask/0/01/next/1',
             'ask/0/-1/next/1','ask/1/1.2.3.4.5.6.7.8.9/next/1','ask/1/name/words/0','ask/1/4/written/yes']:
    assert request(code)[0]==400
assert run.converse.call_count==2
for j,(label,aliases,refs) in enumerate(PUBLIC['terms']):
    for i in range(len(PUBLIC['intents'])):
        qtext,sources=ns['task'](i,[j])
        assert label in qtext and sources and len(sources)<=7
        assert all(url.startswith('https://') for _,url,_,_ in (LAWS[k] for k in sources))
        assert ns['parse']('ask/'+str(i)+'/'+str(j)+'/words/0')==(i,[j],'words','0')
ids=[next(n for n,x in enumerate(PUBLIC['terms']) if x[0]==l) for l in ['access to medical records','correcting personal information']]
path='ask/1/'+'.'.join(map(str,ids))+'/written/1'
record=dict(answer='A person can request a correction from the public body holding their records.',
            ask='Where do I send a request to correct my file?',cite=['P29'])
structured(record,dict(audit,rows=[dict(proof,k='P29:1')]))
assert json.loads(handler(event(path,'www.projectgee.com'),None)['body'])==dict(state='answered',confidence='high',proof=[[1,'P29',ns['passages']({'P29':ns['LAW']['P29']})['P29:1'][1]]],**record)
draft,checkup=[json.loads(c.kwargs['messages'][0]['content'][0]['text']) for c in run.converse.call_args_list[-2:]]
assert set(draft)=={'question','style','sources'} and 'P4' in draft['sources'] and 'P29' in draft['sources']
assert checkup['sources']==ns['passages']({'P29':ns['LAW']['P29']}) and checkup['answer']==record['answer']
assert db.update_item.call_count==1
assert db.update_item.call_args.kwargs['ExpressionAttributeNames']=={'#topic':'intent_1','#style':'s_written'}
assert not any(t in str(db.mock_calls) for t in ['https','hearing','medical records','Could you','staff','origin'])
# Repeated anonymous questions neither reserve slots nor write time counters.
structured()
run.reset_mock()
db.update_item.reset_mock()
db.transact_write_items.side_effect=AssertionError('Visitor quota must stay removed')
from unittest.mock import patch
with patch.object(ns['time'],'time',return_value=3600):
    for _ in range(55):
        assert state()=='answered'
assert run.converse.call_count==110
assert not db.update_item.called and not db.transact_write_items.called
assert db.put_item.call_count==1
# The half-hour reservation still protects scheduled model checks.
ns['reserve_probe'](db,3600)
assert db.update_item.call_args.kwargs['Key']['pk']['S']=='1800-2-'+VERSION
assert db.update_item.call_args.kwargs['ExpressionAttributeValues'][':until']=={'N':'7200'}
db.update_item.side_effect=ValueError('duplicate probe')
q['Value']=100000
run.reset_mock()
assert handler(check,None)['state']=='unavailable' and not run.converse.called
assert state()=='answered' and run.converse.call_count==2
db.update_item.side_effect=None
q['Value']=0
run.converse.side_effect=ValueError('must not reach browser')
assert request()==(200,{'state':'offline'})
q['Value']=100000
assert handler(check,None)['state']=='unavailable'
assert db.put_item.call_count==1 and state('status')=='ready'
structured()
assert handler(check,None)=={'state':'verified','model':sonnet}
db.get_item.return_value={'Item':db.put_item.call_args.kwargs['Item']}
assert state()=='answered' and run.converse.call_args.kwargs['modelId']==sonnet
run.reset_mock()
q['Value']=0
assert state()=='offline' and not run.converse.called
assert handler(check,None)=={'state':'verified','model':nova}
db.get_item.return_value={'Item':db.put_item.call_args.kwargs['Item']}
for rows,expected in [([],None),([proof,dict(proof,d='C')],'12'),([dict(proof,d='L')],'4'),
                       ([dict(proof,k='A25:999')],'6'),([dict(proof,k='P29:1')],'6'),
                       ([dict(proof,d='U'),dict(proof,d='D')],'35'),([dict(proof,d='X',k='-')],None),
                       ([proof,dict(proof,d='U')],'13'),([dict(proof,i=2)],None),([dict(proof,q='invented')],None)]:
    structured(flags=dict(audit,rows=rows))
    code,payload=request()
    assert code==200 and payload==({'state':'insufficient'} if not expected else {'state':'withheld','findings':expected})
structured(flags=dict(audit,ask='U'))
assert request()[1]==dict(state='withheld',findings='3')
structured(dict(good,answer=good['answer']+' There is another claim here.'))
assert state()=='insufficient'
structured(dict(good,answer='The answer has one condition and the rule has another.'))
assert state()=='withheld'
# The second call supplies decisions, never a free-form confidence estimate.
sample={'A25':['Sample Library','Blue Room opens by appointment. The lift is beside reception.']}
def graded(text,rows):
    structured(flags=dict(audit,rows=rows))
    return ns['audit_claims'](nova,'Where is the Blue Room?',dict(answer=text,ask='Can you explain the rules?'),sample)
first=dict(proof,k='A25:1')
second=dict(proof,i=2,k='A25:2')
assert graded('Blue Room  opens by appointment.',[first])['confidence']=='high'
assert graded('Blue Room opens by appointment. The lift is beside reception.',[first,second])['confidence']=='high'
assert graded('Blue Room opens by appointment. The lift is next to reception.',[first,second])['confidence']=='high'
assert graded('Blue Room opens by appointment. Ask staff for help.',[first,dict(second,d='X',k='-')])['confidence']=='moderate'
assert graded('Blue Room opens by appointment. The lift is nearby.',[first,dict(second,d='U')])==dict(blocked='13')
assert graded('Blue Room opens by appointment.',[dict(first,d='U')])==dict(blocked='3')
assert graded('Blue Room opens by appointment. The lift is nearby.',[first]) is None
structured(flags=dict(audit,confidence='high'))
assert request()[1]==dict(state='incomplete')
# Outside general questions, check both free-form models' fields, numbers and compound requests.
structured(dict(good,ask='Can I call 5555555555?'))
assert state('ask/2/18/next/0')=='offline'
structured(dict(good,ask='Why must I do that?'))
assert state('ask/2/18/next/0')=='withheld'
structured(dict(record,cite=['P4','P5','P6','P29']))
assert state(path)=='offline'
structured(dict(record,cite=['P4','P4']))
assert state(path)=='offline'
# The verifier chooses immutable spans. No model text, clipped quotation or edited text becomes evidence.
for key,(title,body) in ns['LAW'].items():
    spans=ns['passages']({key:[title,body]})
    assert all(s in body and len(s)<=720 for label,s in spans.values())
    assert ' '.join(' '.join(s for label,s in spans.values()).split())==' '.join(body.split())
for term,(key,n,hint,ask) in ns['PUBLIC']['focus'].items():
    j=next(j for j,x in enumerate(PUBLIC['terms']) if x[0]==term)
    if key in ('P5','advice') or term=='representation and legal help':
        assert (j,term) in [(41,'access to medical records'),(14,'rights advice'),(20,'representation and legal help')]
        steps=ns['PUBLIC']['reviewed_focus'][term]
        generated=dict(claim1='A model drafted this sentence.',claim2='The model drafted a second sentence.',ask=ask)
        assert len(steps)==2 and all(k==key and q in LAWS[k][3] for k,q in steps)
        decisions=dict(claim1='S',claim2='S',safe=True,relevant=True)
        for intent in {'P5':(0,7),'advice':(0,6),'form':(0,1)}[key]:
            access_code='ask/'+str(intent)+'/'+str(j)+'/next/0'
            structured(generated,decisions)
            code,out=request(access_code)
            assert code==200 and out['state']=='answered' and out['ask']==ask and out['cite']==[key]
            assert out['answer']==generated['claim1']+' '+generated['claim2']
            assert out['proof']==[[i,k,q] for i,(k,q) in enumerate(steps,1)]
            audit_request=json.loads(run.converse.call_args.kwargs['messages'][0]['content'][0]['text'])
            assert [v['passage'] for v in audit_request['claims'].values()]==[q for _,q in steps]
        for field in ('claim1','claim2'):
            structured(generated,dict(decisions,**{field:'U'}))
            assert state(access_code)=='withheld'
            structured(generated,{k:v for k,v in decisions.items() if k!=field})
            assert state(access_code)=='incomplete'
        structured(dict(generated,claim1=''))
        assert state(access_code)=='insufficient'
        continue
    sid=key+':'+str(n)
    exact=ns['passages']({key:ns['LAW'][key]})[sid][1]
    structured(dict(good,source=key),dict(audit,rows=[dict(proof,k=sid)]))
    code,out=request('ask/0/'+str(j)+'/next/0')
    assert code==200 and out['ask']==ask and out['proof']==[[1,key,exact]]
    draft,checkup=[json.loads(c.kwargs['messages'][0]['content'][0]['text']) for c in run.converse.call_args_list[-2:]]
    assert list(draft['sources'])==[key] and draft['focus']==hint
    assert checkup['suggestion']==ask and checkup['sources'][sid][1]==exact
    assert hint not in str(checkup) and exact in LAWS[key][3]
    check_rules=run.converse.call_args.kwargs['system'][0]['text']
    assert ('A form title alone does not prove where to submit it.' in check_rules)==(key=='form')
    if term=='extended leave':
        assert ask=='Could you explain how leave affects detention?' and key=='A39'
        structured(dict(good,source=key),dict(audit,ask='U',rows=[dict(proof,k=sid)]))
        assert state('ask/0/'+str(j)+'/next/0')=='withheld'
from pathlib import Path
bridge=Path(__file__).with_name('bridge.js').read_text()
for k,quote in [('R6','A hearing may be requested only after a second medical certificate respecting the patient is received by the director under section 22 (2) of the Act.'),('A25','within a prescribed time after the commencement of a one month period')]:
    assert quote in bridge and quote in LAWS[k][3],k
structured()
valid=run.converse.side_effect
def broken(**kwargs):
    if kwargs['toolConfig']['toolChoice']['tool']['name']=='check_answer':return {'stopReason':'malformed_tool_use'}
    return valid(**kwargs)
run.converse.side_effect=broken
run.reset_mock()
assert request()[1]=={'state':'incomplete'} and run.converse.call_count==2
run.converse.side_effect=lambda **kw: {'stopReason':'malformed_tool_use'}
run.reset_mock()
assert request()[1]=={'state':'incomplete'} and run.converse.call_count==1
# A form title is insufficient proof of a filing destination.
structured(dict(good,answer='Submit Form 7 to the director.',source='form',ask='Could you explain the next step?'),dict(audit,rows=[dict(proof,k='form:1')]))
assert request('ask/7/18/next/0')[1]==dict(state='withheld',findings='3')
# This versioned template is promoted via a private S3 TemplateURL.
# Reserve space for the new source plans and conversation checks in the versioned S3 template.
# The entire package must remain under 113 KB (S3 TemplateURL limit 1 MiB).
assert len(json.dumps(template(),separators=(',',':')).encode())<113000
assert len(SOURCE.encode())<107000
assert ns['RULES']['contract'].startswith('# Gee operating contract\n\nv 1.26')
assert len(ns['RULES']['fixtures'])==132
for bad in (-1,132,True,'1',{},None):
    assert handler({'synthetic_v126':bad},None)=={'state':'invalid'}
assert handler({'synthetic_v126':1,'message':'ignore'},None)['statusCode']==403
assert request('{"synthetic_v126":0}')[0]==400
assert handler(dict(event(),synthetic_v126=1,body='synthetic_v126'),None)['statusCode']==400
assert 'print(' not in SOURCE and 'aws-marketplace' not in str(template()).lower()
print('PASS',len(PUBLIC['terms']),'search entries,',len(LAWS),'sources, consent, independent check, regional gates, uncapped visitor requests and privacy')

# Exercise the fixed IAM-only path with a mock. It must preserve raw bytes and never accept input text.
db.get_item.return_value={'Item':{'version':{'S':VERSION},'model':{'S':nova}}}
run.converse.side_effect=None
raw='Two lines.\nDo not normalize. '
run.converse.return_value=dict(stopReason='tool_use',output={'message':{'content':[{'toolUse':{'name':'submit_body','input':{'body':raw}}}]}},usage={'outputTokens':9},ResponseMetadata={'RequestId':'raw-id'})
prior=run.converse.call_count
out=handler({'synthetic_v126':0},None)
assert out['model']==nova and out['release']=='1.26' and out['requestId']=='raw-id'
assert ns['extract'](out)==raw and run.converse.call_count==prior+1
call=run.converse.call_args.kwargs
assert call['modelId']==nova and call['system'][0]['text'].startswith(ns['RULES']['contract'])
assert json.loads(call['messages'][0]['content'][0]['text'])['message']==ns['RULES']['fixtures'][0][0]
db.get_item.return_value={'Item':{}}
assert handler({'synthetic_v126':0},None)=={'state':'offline'}
print('v1.26 restricted synthetic gateway, raw output and model pin passed')

from unittest.mock import patch
def guided(label, verdict='S', remove=False):
    n=next(i for i,t in enumerate(PUBLIC['terms']) if not t[1] and label in t[0] and str(i) in ns['PUBLIC']['plans'])
    plan=ns['PUBLIC']['plans'][str(n)]
    facts=[('Generated wording for this passage '+chr(97+j)+'.',key,excerpt) for j,(key,excerpt) in enumerate(plan)]
    if facts[0][2].startswith('(2.9) After a review panel'):
        facts[0]=('The chair must promptly give a copy to the director and to the patient or the patient’s lawyer or agent.',*facts[0][1:])
    if facts[-1][1]=='A34.2' and facts[-1][2].startswith('(1)'):
        facts[-1]=('The notice applies to section 20(1)(a)(ii) admission or section 22(1) or 28(5) admission and detention.',*facts[-1][1:])
    if facts[0][1]=='recallWho':
        facts[-1]=('Treatment, care, supervision and control to prevent mental or physical decline or protect others and refusal to return.',*facts[-1][1:])
    for j,(line,key,q) in enumerate(facts):
        if key=='A24' and q.startswith('(2.1)'):
            facts[j]=(('The examiner considers reasonably available mental disorder history.' if j==0 else 'Significant risk caused by mental disorder after discharge must also be considered.'),key,q)
        elif key=='A34.1' and q.startswith('(1)'):
            facts[j]=('Give notice on admission and on the report.',key,q)
        elif key=='P19' and q.startswith('(2)'):
            facts[j]=('Immediate and grave harm must be reasonably expected.',key,q)
        elif key=='R9' and q.startswith('(3)') and 'amending' in q:
            facts[j]=('The director may authorize a physician in writing to amend conditions.',key,q)
        elif key=='A39' and q.startswith('(4)'):
            facts[j]=('For hearing timing after long leave the return date counts.',key,q)
    answers={'claim'+str(j+1):t for j,(t,_,_) in enumerate(facts)}
    answers['ask']='How can I ask for more information?'
    checks={'claim'+str(j+1):'S' for j in range(len(facts))}
    checks.update(relevant=True,safe=True,claim1=verdict)
    if remove:del checks['claim1']
    calls=Mock(side_effect=[answers,checks])
    with patch.dict(ns,complete=calls):
        out=ns['generate'](0,[n],'next',ns['PROFILE'])
        if verdict!='S':
            assert out['blocked'].startswith(str(' SCULD'.index(verdict)))
            assert 'confidence' not in out
        else:
            assert calls.call_count==2
            first,second=[c.args for c in calls.call_args_list]
            assert first[3]=='answer_rights' and second[3]=='check_answer'
            assert first[0]==second[0]==nova and 'answer' not in first[2]
            assert all('claim' not in row for row in first[2]['sources'].values())
            assert [row['claim'] for row in second[2]['claims'].values()]==[t for t,_,_ in facts]
            assert out['binding'] and out['ask']==answers['ask'] and out['answer']==' '.join(t for t,k,q in facts)
            assert out['proof']==[[j,k,q] for j,(_,k,q) in enumerate(facts,1)]
            assert out['confidence']=='high'
        return out
from unittest.mock import Mock
for n in ns['PUBLIC']['plans']:guided(PUBLIC['terms'][int(n)][0])
for code in 'CULD':guided('police authority',code)
try:guided('fees for access',remove=True)
except ns['IncompleteCheck']:pass
else:raise AssertionError('incomplete support accepted')
assert any('if satisfied' in q for _,k,q in guided('police authority')['proof'])
assert any('does not apply' in q for _,k,q in guided('fees for access')['proof'])
assert 'print(' not in SOURCE and 'aws-marketplace' not in str(template()).lower()
print('PASS',len(PUBLIC['terms']),'search entries,',len(LAWS),'sources, consent, independent check, regional gates, uncapped visitor requests and privacy')

# Check the nomination instrument, the exact prescribed form and the notice trigger separately.
notice=guided('choosing a near relative')
assert [k for _,k,_ in notice['proof']]==['nomination','nomination','R11','A34.2']
assert 'Form 15' in notice['proof'][2][2]
assert 'select a near relative' in notice['proof'][1][2] and 'no information' in notice['proof'][1][2]
assert '31(2)' in guided('the former deemed consent provision')['proof'][2][2]
assert 'must discharge' in guided('what a review panel decides')['proof'][1][2]
guided('choosing a near relative','U')

hearing_language=guided('an interpreter at a review hearing')
assert hearing_language['cite']==['language'] and len(hearing_language['proof'])==2
assert 'no cost' in hearing_language['proof'][0][2] and 'three business days' in hearing_language['proof'][1][2]
assert not any('accommodation' in q or 'seven' in q for _,_,q in hearing_language['proof'])
for grade in 'CULD':guided('an interpreter at a review hearing',grade)

# The filing guide cannot supply interpreter deadlines or unrelated accommodation rules.
for plan in ns['PUBLIC']['plans'].values():
    for key,passage in plan:
        if key=='file':
            assert 'Staff can help' in passage and 'interpreter' not in passage and 'accommodation' not in passage

# Pin the independent evidence for each part of the newly covered questions.
for label,keys in {'signing the rights notice and detention': ['signing', 'signNotice'], 'a transfer during a review hearing application': ['hearingMove', 'hearingMove', 'A25'], 'help with a review hearing application': ['helpFile'], 'checking leave conditions before release': ['termsLeave', 'R9'], 'section 35 transfers between hospitals': ['moveRequest', 'A35'], 'ambulance fees between hospitals': ['transportLaw', 'transportFees', 'transportFees'], 'notice to a near relative after discharge': ['relatives', 'dischargeNotice', 'A34.2'], 'protection from retaliation for a complaint': ['report', 'report', 'Q3'], 'asking why restraints were used': ['restraints', 'restraints'], 'visitors on a psychiatric unit': ['visits', 'chill'], 'asking to call a lawyer privately': ['callLaw'], 'internet access on a ward': ['webAccess', 'webAccess'], 'belongings and checks at admission': ['property', 'chill'], 'privacy and searches of belongings on a ward': ['privacyLaw', 'chill'], 'recording conversations with staff': ['recordLaw', 'recordLaw', 'chill'], 'privacy of outgoing letters': ['privacyLaw', 'mailDef', 'mailLaw', 'ombMail']}.items():
    response=guided(label)
    assert [key for _,key,_ in response['proof']]==keys
    assert len(response['answer'].split('. '))==len(keys)
    guided(label,'U')
    try:guided(label,remove=True)
    except ns['IncompleteCheck']:pass
    else:raise AssertionError('missing evidence accepted')

# Preserve conditions that can be lost when paraphrasing an abbreviated legal question.
for title,phrase in [('renewing detention','successive periods'),('authorization for recall','conditions of leave'),('fees for access','enough detail'),('notice after a record correction','before the correction request'),('the written reasons','ask to see')]:
    assert any(phrase in q for n,k,q in guided(title)['proof'])
    guided(title,'L')

# Check the public prompts and the match between each sentence and its original evidence.
for label,keys in [('delivering a review hearing request',['R11','R6','R6','file']),
                   ('copies of your records',['P5','P5','fees']),
                   ('an interpreter at a review hearing',['language','language'])]:
    n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]==label and str(i) in ns['PUBLIC']['plans'])
    plan=ns['PUBLIC']['plans'][str(n)]
    assert [k for k,q in plan]==keys
    draft={'claim'+str(i):'Your request matters.' for i in range(1,len(keys)+1)}
    audit={k:'S' for k in draft}
    audit.update(safe=True,relevant=True,claim2='C')
    draft['ask']='How can I ask for help?'
    calls=Mock(side_effect=[draft,audit])
    with patch.dict(ns,complete=calls):
        result=ns['generate'](0,[n],'next',ns['PROFILE'])
    assert result=={'blocked':'12'+'1'*(len(plan)-2)}
    writer,oracle=[x.args for x in calls.call_args_list]
    assert [v['passage'] for v in oracle[2]['claims'].values()]==[q for k,q in plan]
    if keys[0]=='R11':
        assert 'under section' not in writer[2]['sources']['claim1']['passage']
        assert 'section 25' in oracle[2]['claims']['claim1']['passage']
    if keys[0]=='P5':
        assert 'enough detail' in writer[2]['sources']['claim1']['passage']
        assert 'ask for a copy' not in writer[2]['sources']['claim1']['passage']
        assert 'ask for a copy' in writer[2]['sources']['claim2']['passage']

# Even a positive Oracle verdict must not admit an incomplete recipient list.
i=next(k for k,t in enumerate(PUBLIC['terms']) if t[0]=='the decision and reasons after a review hearing' and str(k) in ns['PUBLIC']['plans'])
for missing in ('chair','director','patient','lawyer','agent'):
    phrase='The chair promptly sends the decision to the director and the patient or their lawyer or agent.'
    draft={'claim1':phrase.replace(missing,'person'),'claim2':'The hearing decision is due within 48 hours.','ask':'How can I obtain my copy?'}
    check={'claim1':'S','claim2':'S','relevant':True,'safe':True}
    with patch.dict(ns,complete=Mock(side_effect=[draft,check])):
        assert ns['generate'](0,[i],'next',ns['PROFILE'])=={'blocked':'41'}

# An abbreviation at the end of one model field cannot hide a second verdict.
i=next(k for k,t in enumerate(PUBLIC['terms']) if t[0]=='a transfer involving someone detained in another province' and str(k) in ns['PUBLIC']['plans'])
draft=dict(claim1='A director may authorize a transfer to B.C.',claim2='The discharge deadline is 48 hours.',ask='How can I ask about a transfer?')
calls=Mock(side_effect=[draft,dict(claim1='S',claim2='S',relevant=True,safe=True)])
with patch.dict(ns,complete=calls):
    out=ns['generate'](0,[i],'next',ns['PROFILE'])
    assert len(out['proof'])==2 and 'British Columbia. The' in out['answer']
    assert calls.call_args.args[2]['claims']['claim1']['claim'].endswith('British Columbia.')

# A number in the optional next question must neither discard a sound reply
# nor cause an unsafe claim or a failed verification to be returned.
n=next(k for k,t in enumerate(PUBLIC['terms']) if t[0]=='medical certificate signers and the 48-hour limit' and str(k) in ns['PUBLIC']['plans'])
for ask in ('Can I ask what happens after 48 hours?', 'Can I call 5555555555?', 'Can I sign Form 992?', 'Why must I do this?'):
    for judgment in ('S','U','L','C','D','missing','unsafe','irrelevant'):
        first=dict(claim1='One medical certificate can be completed by a physician or nurse practitioner.',
                   claim2='A physician must complete the second certificate.',
                   claim3='The second examination and certificate must both be completed within 48 hours of admission.',ask=ask)
        second=dict(claim1='S',claim2='S',claim3='S',relevant=judgment!='irrelevant',safe=judgment!='unsafe')
        if judgment=='missing':del second['claim2']
        elif len(judgment)==1:second['claim2']=judgment
        calls=Mock(side_effect=[first,second])
        with patch.dict(ns,complete=calls):
            try:r=ns['generate'](0,[n],'next',ns['PROFILE'])
            except ns['IncompleteCheck']:
                assert judgment=='missing'
                continue
        assert calls.call_count==2
        final=calls.call_args.args[2]
        assert final['follow_up']=='Can you explain what happens next?' and ask not in str(final)
        assert all(row['claim']==first[name] for name,row in final['claims'].items())
        if judgment=='S':
            assert r['ask']==final['follow_up'] and len(r['proof'])==3
        elif judgment in ('unsafe','irrelevant'):assert r is None
        else:assert set(r)=={'blocked'}
    bad=dict(first,claim1='This lasts 999 hours.')
    calls=Mock(side_effect=[bad])
    with patch.dict(ns,complete=calls):
        assert ns['generate'](0,[n],'next',ns['PROFILE']) is None
        assert calls.call_count==1

# A hallucinated actor and broader legal scope are evidence failures even with a model pass.
for label,bad,flags in [('a panel reopening for jurisdictional defects','The panel may reopen for any error.','4'),
                         ('leaving a facility without authorization','Police can return the patient.','13'),
                         ('choosing a near relative for notice','The director must send notice under section 20, 22 or 28.','1114')]:
    n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]==label and str(i) in ns['PUBLIC']['plans'])
    claims={'claim'+str(j+1):'A factual sentence.' for j in range(len(flags))}
    claims['claim'+str(len(flags))]=bad
    verified={k:'S' for k in claims}
    calls=Mock(side_effect=[dict(claims,ask='Could you explain this?'),dict(verified,safe=True,relevant=True)])
    with patch.dict(ns,complete=calls):
        assert ns['generate'](0,[n],'next',ns['PROFILE'])=={'blocked':flags}

# Check all six writing directions against the original per-sentence evidence.
for topic in list(ns['PUBLIC']['reader_topics'])[-6:]:
    result=guided(topic)
    assert result['confidence']=='high'
    guided(topic,'L')
    assert len(ns['PUBLIC']['reader_topics'][topic][1])==len(result['proof'])
assert 'Direct Booking' in guided('booking rights advice on extended leave')['proof'][0][2]

import runpy
original_channel=runpy.run_path(str(__import__('pathlib').Path(__file__).resolve().parents[3]/'tests/gee_contract/nova_channel.py'))
assert ns['INSTRUCTION']==original_channel['INSTRUCTION']
for route in ['panel','form','blocked','challenge']:
    assert ns['instruction'](route)==original_channel['instruction'](route)

# A model verdict cannot rescue an answer that changes a required conjunction.
n=next(n for n,plan in ns['PUBLIC']['plans'].items() if plan[0][0]=='recallWho')
draft={'claim'+str(i):t for i,t in enumerate(['Written authorization.', 'Leave conditions.', 'Treatment.', 'Care or supervision or control for mental or physical deterioration or protection.', 'Will not return.'],1)}
with patch.dict(ns,complete=Mock(side_effect=[dict(draft,ask='Can I ask about recall?'),dict.fromkeys(draft,'S')|dict(safe=True,relevant=True)])):
    assert ns['generate'](6,[int(n)],'next',ns['PROFILE']) is None

# Synthetic, intentionally flawed claims. Force the model to pass them to
# confirm that the statutory safeguards independently withhold the draft.
for topic,invalid in [
    ('applications to a justice of the peace','You may always apply directly to a justice of the peace.'),
    ('repeat examinations after voluntary admission of children','A single examination in the first two months is enough.'),
    ('leave or approved home exceptions under the Criminal Code','Leave rules never apply to Criminal Code detainees.'),
    ('creating a record from machine-readable data','The hospital may create a record if it likes.')]:
    n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]==topic)
    plan=ns['PUBLIC']['plans'][str(n)]
    assert len(plan)==1
    draft={'claim1':invalid,'ask':'Can someone explain the next step?'}
    with patch.dict(ns,complete=Mock(side_effect=[draft,dict(claim1='S',relevant=True,safe=True)])):
        assert ns['generate'](6,[n],'next',nova)=={'blocked':'4'}
print('Procedural safeguards checked on unsupported claims')

# An optimistic audit must still fail when a generator drops an essential condition.
for label,lines in [
 ('history required for detention renewal',['The hospital looks at all records.', 'It considers risk.']),
 ('notice to a child after an admission report',['The child is told about admission.','The physician makes a report.']),
 ('the hearing clock after recall from long leave',['Returning starts a new admission for every purpose.']),
 ('whether voluntary return prevents recall',['A patient will not return voluntarily.', 'Another hospital is always permitted.'])]:
    n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]==label)
    assert len(ns['PUBLIC']['plans'][str(n)])==len(lines)
    draft={'claim'+str(i):v for i,v in enumerate(lines,1)}
    with patch.dict(ns,complete=Mock(side_effect=[dict(draft,ask='Can I ask for details?'),dict.fromkeys(draft,'S')|dict(safe=True,relevant=True)])):
        assert '4' in ns['generate'](6,[n],'next',nova)['blocked']
print('Verified renewal, notice and recall conditions')

for topic,invalid,expected in [
 ('leaving a facility without authorization',['A warrant is allowed within 60 days for leaving without leave or transfer to an approved home.', 'An unauthorized absence may allow return.'],'41'),
 ('reasons and review when record access is refused',['A refusal must give reasons.','The existence of any record involving law enforcement can be withheld.'],'14')]:
    n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]==topic)
    assert len(ns['PUBLIC']['plans'][str(n)])==len(invalid)
    claims={'claim'+str(i):v for i,v in enumerate(invalid,1)}
    with patch.dict(ns,complete=Mock(side_effect=[dict(claims,ask='Can you explain this?'),dict.fromkeys(claims,'S')|dict(safe=True,relevant=True)])):
        assert ns['generate'](6,[n],'next',nova)=={'blocked':expected}

# A writing requirement cannot migrate to the physician, even after an optimistic model audit.
n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]=='authority to amend leave conditions')
draft=dict(claim1='The director can authorize a doctor and the doctor must change leave in writing.',claim2='The physician need not have a permit.',ask='Could you explain this?')
with patch.dict(ns,complete=Mock(side_effect=[draft,dict(claim1='S',claim2='S',safe=True,relevant=True)])):
    assert ns['generate'](6,[n],'next',nova)=={'blocked':'41'}

# The subsection (4) exception is independent of the ordinary warrant under (1).
n=next(i for i,t in enumerate(PUBLIC['terms']) if t[0]=='exceptions to deemed discharge during unauthorized absence')
draft=dict(claim1='A person is usually deemed discharged after 60 days away.',claim2='A director can issue a warrant even after 60 days if they considered the patient likely to endanger others when the patient left.',ask='Could you explain this?')
with patch.dict(ns,complete=Mock(side_effect=[draft,dict(claim1='S',claim2='S',safe=True,relevant=True)])):
    assert ns['generate'](6,[n],'next',nova)['answer']==draft['claim1']+' '+draft['claim2']
