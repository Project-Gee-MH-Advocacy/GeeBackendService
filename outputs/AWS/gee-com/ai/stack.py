"""Package the public rights index and verified B.C. source edition."""
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PUBLIC = json.loads((ROOT/'public.json').read_text())
import base64,lzma
raw=(ROOT/'sources.json').read_bytes()
assert hashlib.sha256(raw).hexdigest()=='b0b8faea45231f1e49e1c2c13a997dee71fa9c075b5d9c9578d0a333635e3fff'
LAWS=json.loads(raw)
assert all(url.startswith('https://') for _,url,_,_ in LAWS.values())
assert all(key in LAWS for _,_,refs in PUBLIC['terms'] for key in refs)
CONFIG=dict(PUBLIC,terms=[[k,r] for k,_,r in PUBLIC['terms']])
# Focus broad public topics on the most relevant provision. Only retrieval hints:
# an independent check still has to support every claim against the pinned edition.
# Canonical term -> source, most relevant passage, reading focus, question for staff.
# With a different intent or combined topics the full search results remain available.
FOCUS={
    'involuntary admission criteria':('A22', 4, 'Give one requirement for the medical certificate, including an examination. Do not present it as the whole test. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain the admission criteria?'),
    'medical certificates under section 22':('A22', 4, 'Describe the examination requirement for a medical certificate. No timing or list of criteria. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain the certificate requirements?'),
    'whether signing Form 13.1 is optional':('reason', 4, 'Say only whether signing the notice is optional. Do not put a number in the answer. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain my options for signing?'),
    'booking rights advice on extended leave':('book', 3, 'Identify the separate booking instructions for extended leave. Do not guess any steps. One short sentence on this point alone. Keep necessary conditions.', 'Could you show me where to find booking information?'),
    'delivering a review hearing request':('R6', 3, 'Identify the recipient of a request for a review hearing. Do not assume eligibility or a deadline. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain the hearing request process?'),
    'access to documents for a review hearing':('A24.3', 1, 'Focus only on the ability of a review panel to order production of documents before its decision. Do not promise access. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain how to ask about documents?'),
    'giving evidence at a review hearing':('A25', 7, 'Preserve the panel’s test of material interest or relevant knowledge. No guarantee for relatives. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain how to ask about giving evidence?'),
    'help with a review hearing application':('form', 1, 'Describe only the option to request representation. Do not assume form-filling help is available. One short sentence on this point alone. Keep necessary conditions.', 'Who could I ask for help with the application?'),
    'court review of detention':('A33', 3, 'Describe applying to court when the patient believes a certificate lacks legal authority. No promise of release. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain my options for court review?'),
    'authorization for recall from leave':('R9', 3, 'Explain only how a director can authorize a physician to recall a patient on leave. Include written authorization. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain what conditions apply to recall?'),
    'the definition of an approved home':('A1', 1, 'Define approved home using only its definition in the first entry. No section number. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain what an approved home is?'),
    'a transfer involving someone detained in another province':('A42', 1, 'Identify the written request needed from the other province’s appropriate mental health authority. Never say transfer is automatic. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain what a transfer would involve?'),
    'notice to a near relative after discharge':('A34.2', 2, 'Describe notice to a known near relative immediately after discharge. Do not promise notice to every family member. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain who might receive notice?'),
    'voluntary admission of minors':('A20', 1, 'State just who may request voluntary admission for a child under sixteen. Say under sixteen. Do not describe approval or any second step. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain the admission process for a minor?'),
    'review of admission for a young patient':('A21', 1, 'For a patient under sixteen admitted at an eligible adult’s request, include the child asking to leave and no eligible adult asking for discharge. Say under sixteen without age units or duration. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain the conditions for a review?'),
    'access to part of a record':('P4', 2, 'Explain reasonable separation of exempt information and release of the remainder. No absolute promise. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain how to ask about partial access?'),
    'notice after a record correction':('P29', 3, 'Name the categories of past recipients. Say the time restriction applies. The interface shows the precise time limit. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain who may be notified?'),
    'filing a discrimination complaint':('H21', 1, 'Describe how a person alleging a Human Rights Code violation may file with the tribunal in a form it accepts. Do not decide the claim. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain how to ask about filing a complaint?'),
    'secure room seclusion standards':('secure', 2, 'Give one standard about food or fluids in a secure room. Say it is guidance. Do not give clinical instructions. One short sentence on this point alone. Keep necessary conditions.', 'Could you explain the seclusion standards?'),
    'a review hearing request on a patient’s behalf':('A25',1,'Say who can request a review hearing for a detained patient. No filing instructions.','Could you explain my options?'),
    'whether a second opinion requires a treatment change':('A31',2,'Explain the duty to consider changes after a second opinion. Never promise a change.','Could you explain what happens after a second opinion?'),
    'rights advice without signing Form 13.1':('reason',5,'Address the reader as you. Say whether signing is necessary to request a meeting with a Rights Advisor.','How could I ask for a meeting?'),
    'a second opinion':('A31',1,'Describe the purpose of requesting a second opinion for eligible patients, with the once-per-period limit.','How can I find out if I can request another opinion now?'),
    'rights advice':('advice',1,'Explain the role of an independent rights advisor.','How could I speak with a rights advisor?'),
    'review hearings':('A25',3,'Explain the purpose of a review panel hearing.','Could you explain what a review panel considers?'),
    'representation and legal help':('form',1,'Name the form and the review panel hearing. Say request, never promise a lawyer.','Who can help me explore representation for a review hearing?'),
    'extended leave':('A39',1,'Explain what leave itself does not change about authority to detain.','Could you explain how leave affects detention?'),
    'transfer between hospitals':('A35',1,'Describe ordinary transfers under section 35(1) only. Include benefit to the patient and agreement of both directors.','Who could explain whether a transfer is possible for me?'),
    'complaints about care':('Q3',1,'Locate the complaint office by where care was provided or requested, not where the person lives.','How do I find the right complaint office?'),
    'interpreter or language support':('book',2,'Mention the setting in the answer: booking a rights advice meeting.','How can I ask for language support for a rights advice meeting?'),
    'correcting personal information':('P29',1,'Describe asking the head of the public body for a correction, never promise a change.','How can I submit a correction request?'),
    'access to medical records':('P5',1,'Explain how to request your own records. Include enough detail, writing and the public body believed to hold them.','What details should I include if I write a request?'),
}
assert all(any(title==t and k in keys for t,keys in CONFIG['terms']) for title,(k,*_) in FOCUS.items())
CONFIG['focus']=FOCUS
# Closed, public concepts. Keep all legal conditions and the matching quotations together.
graw=(ROOT/'guide.json').read_bytes()
assert hashlib.sha256(graw).hexdigest()=='d107f6263e187a911f8d1a20a7835cca8bde9ec37bc1719e72086492264c1b4f'
guide=json.loads(graw)
assert not LAWS.keys() & guide['sources'].keys()
LAWS.update(guide['sources'])
assert all(url.startswith('https://') for _,url,_,_ in LAWS.values())
START=len(PUBLIC['terms'])
VERIFIED=[]
CONFIG['plans']={}
CONFIG['points']={}
for label,signals,facts,ask in guide['goals']:
    index=len(PUBLIC['terms'])
    assert 1<=len(facts)<=6 and ask.endswith('?') and len(ask)<195
    assert all(q and q in LAWS[key][3] and t.endswith('.') for t,key,q in facts)
    cite=list(dict.fromkeys(k for _,k,_ in facts))
    CONFIG['plans'][str(index)]=[[k,q] for _,k,q in facts]
    CONFIG['terms'].append([label,cite])
    if label in guide.get('focus',{}):
        points=guide['focus'][label]
        assert len(points)==len(facts)
        CONFIG['points'][str(index)]=points
    # Keep the actor, statutory scope and trigger of these rules in the draft.
    for j,(_,key,quote) in enumerate(facts):
        point=None
        if key=='A41':
            point=('Director may issue a warrant within 60 days after leaving. Name all three exclusions: no release on leave, no transfer to an approved home, no discharge.' if not j else
                   'within 48 hours, patient may be apprehended for return even without a warrant. Use passive voice. No named actor or other detail')
        if key=='A34.2' and quote.startswith('(1)'):
            point='write the exact legal references 20(1)(a)(ii), 22(1) and 28(5) for immediate written notice by director. Preserve alternatives and admission and detention'
        if key=='Q4' and not j:point='only for EXTERNAL complaints, explain referral with consent and directions. Start with For an external complaint'
        if point:CONFIG['points'][str(index)][j]=point
    PUBLIC['terms'].append([label,[],cite])
    def seal(values):
        return base64.b64encode(hashlib.sha256(json.dumps(values,ensure_ascii=False,separators=(',',':')).encode()).digest()).decode('ascii')
    VERIFIED.append([signals,seal([cite,list(dict.fromkeys((k,q) for _,k,q in facts))])])
# Route specific procedural questions ahead of broad subject matches. Keep
# topic IDs stable for older tabs. Only the lookup patterns travel to the page.
provisions=(ROOT/'provisions.json').read_bytes()
assert hashlib.sha256(provisions).hexdigest()=='8f1f13e8f727c94ea2d0e648d6cdf6ffa24494b58bf2820fc4732f0327871911'
PROCEDURE=len(VERIFIED)
for label,signals,steps in json.loads(provisions)['topics']:
    assert label and signals and 1<=len(steps)<=6
    assert all(q and q in LAWS[k][3] and len(q)<=720 and focus for k,q,focus in steps)
    assert not any(t[0]==label for t in PUBLIC['terms'])
    i=str(len(PUBLIC['terms']))
    cite=list(dict.fromkeys(k for k,_,_ in steps))
    plan=[[k,q] for k,q,_ in steps]
    CONFIG['plans'][i]=plan
    CONFIG['points'][i]=[goal for _,_,goal in steps]
    CONFIG['terms'].append([label,cite])
    PUBLIC['terms'].append([label,[],cite])
    VERIFIED.append([signals,seal([cite,list(dict.fromkeys(map(tuple,plan)))])])
CONFIG['procedures']={label:json.loads(provisions)['focus'].get(label,[None]*len(steps)) for label,_,steps in json.loads(provisions)['topics']}
assert all(len(CONFIG['procedures'][label])==len(steps) for label,_,steps in json.loads(provisions)['topics'])
# Share independently checked steps with the general catalogue. Include only
# claims matching its focused source. Never mix in fees or a different topic.
CONFIG['reviewed_focus']={}
for term,goal in [('access to medical records','copies of your records'),
                  ('rights advice','the role of an independent rights advisor'),
                  ('representation and legal help','legal representation for review hearings')]:
    source,_,_,ask=FOCUS[term]
    units=[fact for label,_,facts,_ in guide['goals'] if label==goal
           for fact in facts if fact[1]==source]
    assert len(units)==2 and all(len(q)<=720 for _,_,q in units)
    CONFIG['reviewed_focus'][term]=[[k,q] for _,k,q in units]
CONFIG['reader_topics']={
        'delivering a review hearing request':('How do I get Form 7 to the Review Board?',[
            'Start with Use. Name the required form and its purpose. No section numbers.',
            'Use active voice. Explain when the director must have received your second medical certificate before you can apply.',
            'Who to give your request to and where the director must send it. Say review panel office.',
            'Only staff help sending the form. No delivery methods.']),
        'an interpreter at a review hearing':('Can I get a free interpreter at my hearing?',[
            'Start with Yes, then explain who can arrange a qualified interpreter at no cost to you.',
            'Tell me who to ask and both timing options. Preserve at least and business days.']),
        'copies of your records':('How do I get a copy of my own medical records from a public body?',[
            'Start with Write. Name the public body you think holds the records and say to describe them clearly. Under 22 words.',
            'Only the choice between getting a copy and looking at your records. No extra conditions, location or examples.',
            'Start with You. Explain which usual access fees you do not pay when requesting your own personal information. No blanket promises.'])
    }
# Directions are not evidence. The checker receives the full original passages.
CONFIG['reader_topics'].update({
    'booking rights advice on extended leave':('Can I arrange rights advice while on extended leave?',[
        'Tell someone on extended leave in the community what to select in the IRAS portal.',
        'What to enter there, never in chat.', 'How you choose a time.']),
    'giving evidence at a review hearing':('Can a family member give evidence at my review hearing?',[
        'Explain what your family member must show the panel before they can speak. Explain they must show the panel a real stake in the hearing or knowledge that matters to it.']),
    'court review of detention':('Can I ask a court to review my detention?',[
        'Can you or someone acting for you apply to court? Keep both alternatives about why you believe the certificate is unjustified or lacks legal authority.',
        'Only discuss when the court may order your release. Keep both alternative grounds. No citations.']),
    'authorization for recall from leave':('Who can recall me from extended leave?',[
        'Use you and doctor. Who can give a doctor written permission to call you back?',
        'What if you do not meet your leave conditions? Keep the other requirements. No numbers or jargon.',
        'Use you. First requirement only. Director or authorized doctor must be satisfied you need treatment in the facility.',
        'Next requirement. You must also need care, supervision and control there to prevent serious mental or physical deterioration or protect you or others.',
        'Final additional requirement. They must also be satisfied you will not return voluntarily.']),
    'notice to a near relative after discharge':('Does a family member have to be notified when I am discharged?',[
        'Explain directly that your chosen near relative can be a friend, caregiver or companion outside your family.',
        'Who must tell your near relative immediately when you are discharged.',
        'If the director or chair cannot identify a near relative explain who can receive notice instead.']),
    'filing a discrimination complaint':('Can I complain about disability discrimination?',[
        'Explain protection against refusal or unfair treatment by public services for mental or physical disability. Keep the genuine and reasonable justification exception.',
        'How you or a group can complain to the Human Rights Tribunal about an alleged violation using a form it accepts.'])
})
# Three distinct requirements in regulation 9(5) share the same full evidence.
recall=next(str(i) for i,t in enumerate(CONFIG['terms']) if str(i) in CONFIG['plans'] and t[0]=='authorization for recall from leave')
last=CONFIG['plans'][recall][-1]
assert last[0]=='R9' and last[1].startswith('(5)')
CONFIG['plans'][recall].extend([last,last])
CONFIG['points'][recall]=CONFIG['reader_topics']['authorization for recall from leave'][1]
# Source notes for drafting only. The second call checks the unabridged passages.
CONFIG['notes']={
 'courtRequest':'you or someone acting for you may ask a court to review your certificate if you believe there is not enough reason or legal authority for it',
 'courtOrder':'court not convinced there is enough reason or legal authority for your certificate: one option is to order your release from the facility',
 'relatives':'near relative: your choice can include a friend, caregiver or companion outside your family',
 'dischargeNotice':'director must notify your near relative in the required way immediately after discharge from the facility',
 'A34.2':'if director or chair has no way to identify your near relatives: notice to the Public Guardian and Trustee instead is enough',
 'recallTerms':'unmet leave conditions: possible recall, only if the other legal requirements are also met',
 'recallWho':'director can give a doctor written authority to call you back from leave',
 'H21':'an individual or group alleging a Human Rights Code violation may complain to the Human Rights Tribunal using a form the tribunal accepts',
 'disability':'services offered to the public: no denial or unfair treatment because of physical or mental disability unless there is a genuine and reasonable justification',
 'A25':'family member like any witness: must show the review panel a real stake in the hearing or knowledge relevant to it to give evidence or make submissions'
}
INDEX={k:[label,text] for k,(label,_,_,text) in LAWS.items()}
# Include the fixed prompts as data with the source index to keep the stack
# small for a versioned CloudFormation TemplateURL. Only string literals enter the bundle.
import ast
src=(ROOT/'answer.py').read_text()
rules={}
for node in ast.parse(src).body:
    if isinstance(node,ast.Assign) and isinstance(node.targets[0],ast.Name) and node.targets[0].id in ('SYSTEM','CHECK'):
        key=node.targets[0].id
        rules[key]=ast.literal_eval(node.value)
        src=src.replace(ast.get_source_segment(src,node),key+"=RULES['"+key+"']")
assert set(rules)=={'SYSTEM','CHECK'}
# The reader and the answer gateway use one pinned public contract.
import html
app=(ROOT.parents[2]/'app.js').read_text()
heading='# Gee operating contract\n\nv 1.26'
closing='**End of Gee operating contract · v 1.26**'
assert app.count(heading)==app.count(closing)==1
contract=html.unescape(heading+app.split(heading,1)[1].split(closing,1)[0]+closing)+'\n'
assert hashlib.sha256(contract.encode()).hexdigest()=='1ec211b2519aa6a4041545a74ff9202c7553ffc323faa7c562bf1307453f0f27'
rules['contract']=contract.split('## 8. Examples')[0].rstrip()
rules['public_channel']=('Public rights channel. The browser has already screened the message locally. '
    'Only approved general topics and reference excerpts are provided. The application owns turn labels, controls, '
    'and citation display. Use only this request’s supplied evidence, never the worked examples. '
    'Distinguish the purpose of a form from authority to file it. Preserve eligibility conditions. '
    'Never infer a filing destination, timing, outcome or system capability. Use one complete plain line per field. '
    'The answer_rights schema below controls this channel.')
probe=(ROOT/'synthetic126.json').read_bytes()
assert hashlib.sha256(probe).hexdigest()=='c282c83d1d87bb82ca6840913bfc09cffb2c3eb108755e2fa0ddfbf516f97fad'
rules['fixtures']=json.loads(probe)
assert len(rules['fixtures'])==132
channel=(ROOT.parents[2]/'tests/gee_contract/nova_channel.py').read_text()
# Store long static instructions in the existing data bundle. Never execute the data.
# All replacements are literal strings with exactly the same value as in answer.py.
for f in ast.parse(src).body:
    if isinstance(f,ast.FunctionDef) and f.name=='grounded':
        for node in sorted(ast.walk(f),key=lambda n:-getattr(n,"lineno",0)):
            if isinstance(node,ast.Constant) and isinstance(node.value,str) and len(node.value)>200:
                old=ast.get_source_segment(src,node)
                assert old and src.count(old)==1 and ast.literal_eval('('+old+')')==node.value
                key='instruction'+str(node.lineno)
                assert key not in rules
                rules[key]=node.value
                src=src.replace(old,"RULES["+repr(key)+"]")

# Bundle the static channel instructions as data, retaining both exact substitutions.
import re
node=next(n for n in ast.parse(channel).body if isinstance(n,ast.Assign) and n.targets[0].id=='INSTRUCTION')
expr=ast.get_source_segment(channel,node.value)
assert expr.startswith('f"""') and expr.endswith('"""') and re.findall(r'{[^}]+}',expr)==['{URGENT}','{PRIVATE}']
rules['channel']=ast.literal_eval(expr[1:])
channel=channel.replace(expr,"RULES['channel'].format(URGENT=URGENT,PRIVATE=PRIVATE)")
# Store static instruction text alongside the other checked prompts.
for f in ast.parse(channel).body:
    if isinstance(f,ast.FunctionDef) and f.name=='instruction':
        for node in sorted(ast.walk(f),key=lambda n:-getattr(n,'lineno',0)):
            if isinstance(node,ast.Constant) and isinstance(node.value,str) and len(node.value)>200:
                literal=ast.get_source_segment(channel,node)
                assert channel.count(literal)==1 and ast.literal_eval(literal)==node.value
                key='channel'+str(node.lineno)
                rules[key]=node.value
                channel=channel.replace(literal,'RULES['+repr(key)+']')
# Keep follow-up instructions as data in the same static bundle. Replace
# literals from the end so earlier AST offsets stay valid.
tree=ast.parse(src)
goals=next(n for n in tree.body if isinstance(n,ast.Assign) and isinstance(n.targets[0],ast.Name) and n.targets[0].id=='GOALS')
func=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=='continue_chat')
literals=[node for node in ast.walk(func) if isinstance(node,ast.Constant) and isinstance(node.value,str) and len(node.value)>64]
for node in sorted(literals,key=lambda n:(n.lineno,n.col_offset),reverse=True):
    literal=ast.get_source_segment(src,node)
    assert src.count(literal)==1 and ast.literal_eval('('+literal+')')==node.value
    key='t'+str(len(rules))
    rules[key]=node.value
    src=src.replace(literal,'RULES['+repr(key)+']')
rules['goals']=ast.literal_eval(goals.value)
src=src.replace(ast.get_source_segment(src,goals),"GOALS=RULES['goals']")
BUNDLE=base64.b85encode(lzma.compress(json.dumps([CONFIG,INDEX,rules],ensure_ascii=False,separators=(',',':')).encode(),preset=9))
# Keep the inline package small. Verify that removing comments, blank lines and
# redundant indentation preserves every statement, expression and string.
compact='\n'.join(' '*((len(line)-len(line.lstrip()))//4)+line.lstrip()
    for line in src.splitlines() if line.strip() and not line.lstrip().startswith('#'))
assert ast.dump(ast.parse(src))==ast.dump(ast.parse(compact))
src=compact+'\n'+channel.split('def raw_issues(',1)[0]

SOURCE=src.replace('BUNDLE',repr(BUNDLE))
# Bind the gateway, browser and both worker implementations to the same edition.
WORKERS=('FindAnswerHandler.java','FactCheckHandler.java','ModelWorker.java','AwsClient.java','Json.java')
worker_bytes=b'\0'.join((ROOT/'workers'/name).read_bytes() for name in WORKERS)
VERSION=hashlib.sha256(SOURCE.encode()+raw+(ROOT/'public.json').read_bytes()+worker_bytes).hexdigest()[:16]
SOURCE = SOURCE.replace('VERSION = None  # packaged by stack.py','VERSION = '+repr(VERSION))
assert 'packaged by stack.py' not in SOURCE

def template():
    resources = {}
    def add(name,kind,**props):
        resources[name] = dict(Type='AWS::'+kind,Properties=props)
    def ref(name):
        return {'Ref':name}
    def arn(name):
        return {'Fn::GetAtt':[name,'Arn']}
    def sub(text):
        return {'Fn::Sub':text}
    def policy(*statements):
        return dict(Version='2012-10-17',Statement=statements)
    def allow(actions, resource, **kwargs):
        return dict(Effect='Allow',Action=actions.split(),Resource=resource,**kwargs)
    def permissions(key, destinations):
        profile = sub('arn:aws:bedrock:ca-central-1:${AWS::AccountId}:inference-profile/'+key)
        models = ['arn:aws:bedrock:'+region+'::foundation-model/'+key[3:] for region in destinations]
        return (allow('bedrock:InvokeModel',profile),
                allow('bedrock:InvokeModel',models,Condition={'StringEquals':{'bedrock:InferenceProfileArn':profile}}))
    ca = ['ca-central-1','ca-west-1']
    nova = ['ca-central-1','us-east-1','us-east-2','us-west-2']
    add('Log','Logs::LogGroup',LogGroupName='/project-g/public/gee-com-answers',
        KmsKeyId=ref('KeyArn'),RetentionInDays=14)
    add('Counts','DynamoDB::Table',BillingMode='PAY_PER_REQUEST',
        AttributeDefinitions=[dict(AttributeName='pk',AttributeType='S')],
        KeySchema=[dict(AttributeName='pk',KeyType='HASH')],
        TimeToLiveSpecification=dict(AttributeName='expires',Enabled=True),
        SSESpecification=dict(SSEEnabled=True,SSEType='KMS',KMSMasterKeyId=ref('KeyArn')))
    profiles = [('ca.anthropic.claude-sonnet-5-5',ca), ('us.amazon.nova-2-lite-v1:0',nova)]
    trust = policy(dict(Effect='Allow',Action='sts:AssumeRole',Principal={'Service':'lambda.amazonaws.com'}))
    logs = allow('logs:CreateLogStream logs:PutLogEvents',arn('Log'))
    logging = dict(LogGroup=ref('Log'),LogFormat='JSON',ApplicationLogLevel='FATAL',SystemLogLevel='WARN')
    for worker,name in [('FindAnswer','gee-find-answer'),('FactCheck','gee-fact-check')]:
        scope = policy(logs, *(grant for key,regions in profiles for grant in permissions(key,regions)))
        add(worker+'Role','IAM::Role',AssumeRolePolicyDocument=trust,
            Policies=[dict(PolicyName='InvokeApprovedModels',PolicyDocument=scope)])
        add(worker,'Lambda::Function',FunctionName=name,Role=arn(worker+'Role'),Runtime='java21',
            Handler=worker+'Handler::handleRequest',Timeout=11,MemorySize=512,LoggingConfig=logging,
            Environment={'Variables':{'GEE_REVISION':VERSION,'GEE_WORKERS_SHA256':hashlib.sha256(worker_bytes).hexdigest()}},
            Code=dict(S3Bucket=ref('WorkerBucket'),S3Key=ref('WorkerKey'),S3ObjectVersion=ref('WorkerVersion')))
    role = policy(
        logs,
        allow('dynamodb:GetItem dynamodb:PutItem dynamodb:UpdateItem',arn('Counts')),
        allow('kms:Decrypt kms:Encrypt kms:GenerateDataKey kms:DescribeKey',ref('KeyArn'),
              Condition={'StringEquals':{'kms:ViaService':'dynamodb.ca-central-1.amazonaws.com'}}),
        allow('servicequotas:GetServiceQuota bedrock:GetFoundationModelAvailability','*',
              Condition={'StringEquals':{'aws:RequestedRegion':'ca-central-1'}}),
        allow('bedrock:GetModelInvocationLoggingConfiguration','*',
              Condition={'StringEquals':{'aws:RequestedRegion':sorted(set(ca+nova))}}),
        allow('bedrock:GetInferenceProfile',[sub('arn:aws:bedrock:ca-central-1:${AWS::AccountId}:inference-profile/'+key)
                                             for key,_ in profiles]),
        allow('lambda:InvokeFunction',[arn('FindAnswer'),arn('FactCheck')]))
    add('Role','IAM::Role',AssumeRolePolicyDocument=trust,
        Policies=[dict(PolicyName='PublicQuestions',PolicyDocument=role)])
    add('Answer','Lambda::Function',Role=arn('Role'),Runtime='python3.13',Handler='index.handler',
        Timeout=25,MemorySize=256,Environment={'Variables':{'TABLE':ref('Counts')}},
        LoggingConfig=logging,
        Code={'ZipFile':SOURCE})
    add('Invoke','Lambda::Permission',Action='lambda:InvokeFunction',FunctionName=ref('Answer'),
        Principal='apigateway.amazonaws.com',
        SourceArn=sub('arn:aws:execute-api:${AWS::Region}:${AWS::AccountId}:${Gateway}/$default/POST/gee-answer'))
    add('Target','ApiGatewayV2::Integration',ApiId=ref('Gateway'),IntegrationType='AWS_PROXY',
        IntegrationUri=arn('Answer'),PayloadFormatVersion='2.0',TimeoutInMillis=27000)
    add('Route','ApiGatewayV2::Route',ApiId=ref('Gateway'),RouteKey='POST /gee-answer',AuthorizationType='NONE',
        Target=sub('integrations/${Target}'))
    resources['Route']['DependsOn'] = 'Invoke'
    add('Probe','Events::Rule',ScheduleExpression='rate(30 minutes)',State='ENABLED',
        Targets=[dict(Arn=arn('Answer'),Id='Fictional',Input='{"check":"fictional"}',
                      RetryPolicy={'MaximumRetryAttempts':0})])
    add('CheckPermission','Lambda::Permission',Action='lambda:InvokeFunction',FunctionName=ref('Answer'),
        Principal='events.amazonaws.com', SourceArn=arn('Probe'))
    return dict(AWSTemplateFormatVersion='2010-09-09',Description='No-login Project Gee public-question assistant, Canada and US',
                Parameters={'Gateway':dict(Type='String'),'KeyArn':dict(Type='String'),
                            'WorkerBucket':dict(Type='String',MinLength=3,MaxLength=63),
                            'WorkerKey':dict(Type='String',MinLength=1,MaxLength=1024),
                            'WorkerVersion':dict(Type='String',AllowedPattern=r'(?!null$)\S+')},
                Resources=resources,Outputs={'Function':{'Value':ref('Answer')},'Revision':{'Value':VERSION}})

if __name__ == '__main__':
    print(json.dumps(template(),separators=(',',':')))

