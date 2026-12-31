"""Project Gee DEV. Only allowlisted general topics can cross the Bedrock boundary."""
from pathlib import Path
from hashlib import sha256
import json, time, threading, collections, sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent))
import sonnet
ROOT=HERE.parents[3]
LIB=ROOT.parent/'che/outputs/Project-G-Reference'
CONTRACT=ROOT.parent/'ref/outputs/Gee-Operating-Contract.md'
CONFIG=HERE.parent/'bedrock.json'
MODEL='ca.anthropic.claude-sonnet-5-5'
REGION='ca-central-1'
def require(ok):
    if not ok:raise ValueError('DEV check failed')
def digest(data):return sha256(data).hexdigest()

# The complete manifest stays outside the server root. Pin exact bytes and metadata.
PINS={
 'notice':('818D1C5F','Mental Health Act · s. 34(1)–(2)',6,11),
 'advisor':('A36030D4','Mental Health Act · s. 34.3(1)–(3)',6,12),
 'hearing':('FD607600','Mental Health Act · s. 25(1)–(2)',6,12),
 'form':('46FCB668','Form 7 · Regulation, printed page 16',11,16),
 'board':('255F8020','Review Board · Form 7 instructions',3,7),
 'fraser':('E6BB9569','Fraser Health · Feedback about patient care quality',3,7)}
# Each fact has its own reference. Never render model-supplied HTML, links or claims.
FACTS={
 'notice':'For detention under section 22(1), the director must give you notice both in writing and aloud.',
 'advisor':'You can ask aloud or in writing to be contacted by an independent rights advisor.',
 'hearing':'If you’re detained under section 22, you or someone acting for you can request a review panel hearing. Timing rules apply.',
 'panel':'The panel considers whether the legal conditions for continuing detention still apply.',
 'form':'Form 7 is the application for a review panel hearing.',
 'board':'Check the Review Board’s instructions for the current form and how to submit it.',
 'fraser':'For this practice draft, use Fraser Health’s Patient Care Quality Office as the recipient. Check the official feedback page before taking any action.'}
TOPICS={
 'rights':('What are my rights in B.C.?',['notice','advisor','hearing']),
 'advisor':('How do I speak to a rights advisor?',['advisor']),
 'notice':('How can I ask for my rights notice?',['notice']),
 'hearing':('How do I request a hearing?',['hearing','form','board']),
 'panel':('What does the review panel decide?',['panel']),
 'form':('Show me Form 7.',['form','board'])}
STEPS={
 'notice':['Could you give me my rights notice and go through it one point at a time?','Could we read the notice together?'],
 'advisor':['Please help me arrange a private meeting with a rights advisor.','I’d like to speak with a rights advisor. Who can help me arrange that?'],
 'hearing':['I’d like a review panel hearing. Could you help me find Form 7?','Can you explain which hearing dates apply to me?'],
 'panel':['What facts are being considered today?','Can you explain the reasons for continuing detention in plain language?'],
 'form':['Could you help me fill out Form 7?','Where can I get the current version of Form 7?']}
STEPS['rights']=[STEPS[k][0] for k in ['notice','advisor','hearing']]
def evidence():
    pins=json.loads((HERE/'pins.json').read_text())
    parts={p['part_id']:p for p in json.loads((LIB/'Parts.json').read_text())}
    sources={s['key']:s for s in json.loads((LIB/'Sources.json').read_text())}
    result={}
    for key,(pid,title,start,end) in PINS.items():
        p=parts[pid]
        require(p==pins[pid])
        path=(LIB/p['file']).resolve()
        require(path.is_relative_to(LIB.resolve()))
        data=path.read_bytes()
        require(digest(data)==p['sha256'])
        lines=data.decode().splitlines()
        require(len(lines)>=end and any(line.strip() for line in lines[start:end]))
        src=sources[p['key']]
        require(all(src[k]==p[k] for k in ('key','seq','url','asset_id','locator')))
        require(p['url'].startswith('https://'))
        result[key]=dict(title=title,url=p['url'],asset=p['asset_id'],seq=p['seq'],part=pid,
                         location=f"{p['locator']} · lines {start+1}–{end} of part",
                         excerpt='\n'.join(data.decode().splitlines()[start:end]),directory=key in ('board','fraser'))
    from source_review import reviewed
    return reviewed(result, FACTS)
def contract():
    data=CONTRACT.read_bytes()
    require(digest(data)==json.loads((HERE/'pins.json').read_text())['contract'])
    text=data.decode()
    # Derive policy from the pinned sections. Do not transmit the internal document.
    section=text.split('## 9. Implementation and release checks')[1].split('## 10.')[0]
    require('Keep automatic model calls disabled' in section and 'Validate source IDs' in section)
    return '6BEB2BE4 · SEQ 16'
def source(key):return 'hearing' if key=='panel' else key
class Model:
    def __init__(self):
        self.client=None
        self.session=None
        self.lock=threading.Lock()
        self.usage=collections.deque()
        self.status='AI off · Prepared replies'
    def connect(self,session,config):
        self.client=None
        self.session=None
        self.status='AI off · Prepared replies'
        require(session.profile_name=='project-g-dev' and session.region_name==REGION)
        require(session.client('sts',config=sonnet.OPTIONS).get_caller_identity()['Account']=='436001847949')
        state=sonnet.check(session,None)['state']
        if state=='pending':
            self.status='AI unavailable · AWS quota below target'
            return
        if state!='ready' or config.get('enableChatSuggestions') is not True:return
        contract()
        self.client=session.client('bedrock-runtime',config=sonnet.OPTIONS)
        self.session=session
        self.status='AI available on request'
    def reserve(self):
        session=self.session
        require(json.loads(CONFIG.read_text()).get('enableChatSuggestions') is True)
        require(sonnet.check(session,None)['state']=='ready')
        stack=session.client('cloudformation',config=sonnet.OPTIONS).describe_stacks(StackName='project-g-identity-dev')['Stacks'][0]
        require(stack['StackStatus'] in ('CREATE_COMPLETE','UPDATE_COMPLETE') and {'Key':'Environment','Value':'DEV'} in stack['Tags'])
        name=next(r['OutputValue'] for r in stack['Outputs'] if r['OutputKey']=='SessionTable')
        # Coordinate the minute with the DEV diagnostic. No question or session content.
        now=int(time.time())
        session.resource('dynamodb',config=sonnet.OPTIONS).Table(name).put_item(
            Item={'pk':'dev#sonnet-probe','untilEpoch':now+61},
            ConditionExpression='attribute_not_exists(pk) OR untilEpoch <= :now',
            ExpressionAttributeValues={':now':now})
    def suggest(self,key):
        require(self.client is not None and key in TOPICS)
        contract()
        refs=evidence()
        question,facts=TOPICS[key]
        context=[dict(claim=FACTS[f],**refs[source(f)]) for f in facts]
        request=json.dumps(dict(question=question,public_sources=context,options=STEPS[key]))
        system=sonnet.SYSTEM
        # Reserve a conservative upper bound, including output and protocol overhead.
        cost=len(request.encode())+len(system.encode())+2048
        with self.lock:
            now=time.monotonic()
            while self.usage and now-self.usage[0][0]>=60:self.usage.popleft()
            require(sum(n for _,n in self.usage)+cost<=100000)
            self.usage.append((now,cost))
        if self.session is not None:self.reserve()
        return sonnet.choose(self.client,request,len(STEPS[key]))

GRAMMAR={'rights':'rights','my rights':'rights','rights advisor':'advisor','form seven':'form',
         'show me form seven':'form','review hearing':'hearing','rights notice':'notice',
         'complaint':'complaint','make a complaint':'complaint','review panel':'panel'}
voice_lock=threading.Lock()
def voice(pcm):
    require(6400<=len(pcm)<=192000 and len(pcm)%2==0)
    from pocketsphinx import Decoder
    with voice_lock:
        dec=Decoder(lm=None,loglevel='FATAL')
        dec.add_jsgf_string('topics','#JSGF V1.0; grammar gee; public <topic> = '+' | '.join(GRAMMAR)+';')
        dec.activate_search('topics')
        dec.start_utt()
        dec.process_raw(pcm,False,True)
        dec.end_utt()
        h=dec.hyp()
        return GRAMMAR.get(h.hypstr) if h else None
