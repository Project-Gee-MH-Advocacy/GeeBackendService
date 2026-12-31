"""Private AWS DEV. The application supplies verified identity, never client-provided claims."""
from pathlib import Path
from datetime import datetime,timezone
import hashlib,json,os,secrets,logging
import boto3, speech
from media import detect,process,COLORS,valid_size,PART

FIXTURES=json.loads(Path(__file__).with_name('fixtures.json').read_text())
TYPES=('text','image','audio','video')
MATTERS=('Divorce','Criminal','Medical')
SCOPES={'Medical Treatment Provider':('Medical',),'Friend or Family Member':('Medical','Divorce'),'Retained Legal Counsel':MATTERS}
def now(): return datetime.now(timezone.utc).strftime('%Y-%m-%d %H:%M:%S UTC')
def require(ok):
    if not ok: raise PermissionError('DEV policy denied')
def digest(data): return hashlib.sha256(data).hexdigest()
def event(action,result,asset=''):
    print(json.dumps({'action':action,'outcome':result,'asset':asset,'time':now()}))

class Store:
    def __init__(self):
        self.s3=boto3.client('s3')
        self.queue=boto3.client('sqs')
        self.table=boto3.resource('dynamodb').Table(os.environ['TABLE'])
        self.bucket=os.environ['BUCKET']
        self.key=os.environ['KEY']
    def get(self,id):
        return self.table.get_item(Key={'id':id},ConsistentRead=True).get('Item')
    def put(self,key,data):
        result=self.s3.put_object(Bucket=self.bucket,Key=key,Body=data,ServerSideEncryption='aws:kms',SSEKMSKeyId=self.key,ChecksumAlgorithm='SHA256')
        require(result['ServerSideEncryption']=='aws:kms' and result['SSEKMSKeyId']==self.key and result.get('VersionId') not in ('null',None))
        return result['VersionId']
    def intake(self,data,category,matters,reporter,description,occurrence='',people=(),desk=None):
        sha=digest(data)
        require(isinstance(matters,list) and 0<len(matters)<=3 and set(matters)<=set(MATTERS))
        require(reporter and 0<len(description.strip())<=480)
        require( sha in FIXTURES and category in COLORS and valid_size(len(data)))
        if occurrence: datetime.strptime(occurrence,'%Y-%m-%d')
        id=secrets.token_hex(16).upper()
        at=now()
        record={'draft':True,'id':id,'seq':0,'created':at[:10],'event':occurrence,'sortDate':occurrence or 'UNKNOWN','updated':at,'category':category,'matters':matters,'description':description,'reporter':reporter,'sha':sha,'status':'SCAN','people':list(people),'grants':[]}
        if desk:record.update(desk=desk,positionNs=__import__('time').time_ns())
        record['version']=self.put('intake/'+id,data)
        self.table.put_item(Item=record,ConditionExpression='attribute_not_exists(id)')
        event('intake','SCAN',id)
        return record
    def original(self,r):
        key={'Bucket':self.bucket,'Key':'intake/'+r['id'],'VersionId':r['version']}
        tags=self.s3.get_object_tagging(**key)['TagSet']
        require({'Key':'GuardDutyMalwareScanStatus','Value':'NO_THREATS_FOUND'} in tags)
        obj=self.s3.get_object(**key)
        require(obj['SSEKMSKeyId']==self.key and obj['ServerSideEncryption']=='aws:kms' and obj['ContentLength']<=PART)
        data=obj['Body'].read(PART+1)
        require(r['sha'] in FIXTURES and digest(data)==r['sha'])
        return data
    def route(self,id,version):
        r=self.get(id)
        require(r and r['version']==version and r['status'] in ('SCAN','QUEUED'))
        kind=detect(self.original(r))
        self.table.update_item(Key={'id':id},UpdateExpression='SET #s=:q, kind=:k',ConditionExpression='(#s=:scan OR #s=:q) AND #v=:v',ExpressionAttributeNames={'#s':'status','#v':'version'},ExpressionAttributeValues={':q':'QUEUED',':scan':'SCAN',':v':version,':k':kind})
        msg=json.dumps({'id':id,'version':version})
        self.queue.send_message(QueueUrl=os.environ[kind.upper()+'_QUEUE'],MessageBody=msg)
        event('route',kind,id)
    def work(self,kind,msg):
        r=self.get(msg['id'])
        require(r and r['version']==msg['version'] and r['kind']==kind)
        if r['status'] in ('TRANSCRIBING','REVIEW','REJECTED','APPROVED','DELETED'): return 'duplicate'
        require(r['status']=='QUEUED')
        outputs,meta=process(kind,self.original(r),r)
        outputs['metadata.json']=json.dumps(meta).encode()
        prefix='derived/'+kind+'/'+r['id']+'/'+secrets.token_hex(12)+'/'
        versions={name:self.put(prefix+name,data) for name,data in outputs.items()}
        audio=speech.extract(self.original(r)) if kind in ('audio','video') else None
        if audio: speech.start(self,prefix,audio,boto3.client('transcribe'))
        self.table.update_item(Key={'id':r['id']},UpdateExpression='SET #s=:r, outputs=:o, prefixKey=:p',ConditionExpression='#s=:q AND #v=:v AND kind=:k',ExpressionAttributeNames={'#s':'status','#v':'version'},ExpressionAttributeValues={':q':'QUEUED',':v':r['version'],':k':kind,':r':'TRANSCRIBING' if audio else 'REVIEW',':o':versions,':p':prefix})
        return 'transcribing' if audio else 'review'
    def review(self,id,version,grants,approver,comment=''):
        current=self.get(id)
        require(current and current.get('matters') and all(g.get('account') and set(current['matters'])<=set(SCOPES.get(g.get('role'),())) for g in grants))
        # Called by the owner-only service after a separate review.
        require(approver and len(comment)<=1000 and current['status']=='REVIEW' and current['version']==version)
        asset=secrets.token_hex(4).upper()
        approved={**current,'id':asset,'draft':False,'approval':{'actor':approver,'stamp':now(),'comment':comment},'grants':grants,'status':'APPROVED','timeline':'approved','job':id}
        files,meta=process(current['kind'],self.original(current),approved)
        approved['pageUIDs']=meta['pageUIDs']
        key='approved/'+asset+'/'+secrets.token_hex(16)+'/copy.pdf'
        approved['copyKey']=key
        approved['copyVersion']=self.put(key,files['copy.pdf'])
        self.table.meta.client.transact_write_items(TransactItems=[
            {'Put':{'TableName':self.table.name,'Item':approved,'ConditionExpression':'attribute_not_exists(id)'}},
            {'Update':{'TableName':self.table.name,'Key':{'id':id},'UpdateExpression':'SET #s=:a, asset=:id','ConditionExpression':'#s=:r AND #v=:v','ExpressionAttributeNames':{'#s':'status','#v':'version'},'ExpressionAttributeValues':{':a':'APPROVED',':id':asset,':r':'REVIEW',':v':version}}}
        ])
        event('review','approved',asset)
        return asset
    def lookup(self,account,role,active,person=None,category=None,start=None,end=None):
        require(active and account and role)
        args={'IndexName':'Timeline','KeyConditionExpression':'timeline=:t','ExpressionAttributeValues':{':t':'approved'},'ProjectionExpression':'id'}
        while True:
            result=self.table.query(**args)
            for hit in result['Items']:
                r=self.get(hit['id'])
                if not r or not r.get('matters') or not set(r['matters'])<=set(SCOPES.get(role,())) or r['status']!='APPROVED' or {'account':account,'role':role} not in r['grants']: continue
                if person and person not in r['people'] or category and category!=r['category']: continue
                if start and r['event']<start or end and (not r['event'] or r['event']>end): continue
                yield {k:r[k] for k in ('id','seq','created','event','updated','category','matters','people','kind')}
            if not result.get('LastEvaluatedKey'): break
            args['ExclusiveStartKey']=result['LastEvaluatedKey']

def handler(event_batch,context):
    kind=os.environ['KIND']
    require(kind in TYPES)
    store=Store()
    if kind in ('audio','video') and event_batch.get('source')=='aws.transcribe':
        return speech.complete(store,event_batch['detail'],boto3.client('transcribe'))
    if event_batch=={'selfTest':True}:
        # No input bytes, asset IDs, paths or destinations can be supplied by the caller.
        results=[]
        for sha,name in FIXTURES.items():
            data=(Path(__file__).parent/'samples'/name).read_bytes()
            require(digest(data)==sha)
            if detect(data)!=kind: continue
            id=sha[:8].upper()
            record={'draft':True,'id':id,'seq':0,'category':'Contemporaneous Evidence','matters':['Medical'],'reporter':'SELF','description':'Fictional '+kind+' processing sample.','event':'2026-12-30','created':now()[:10],'updated':now()}
            outputs,meta=process(kind,data,record)
            outputs['metadata.json']=json.dumps(meta).encode()
            outputs['record.json']=json.dumps(record).encode()
            outputs['fixture.bin']=data
            for filename,body in outputs.items():
                store.put('selftest/'+kind+'/'+id+'/'+filename,body)
            result={'id':id,'files':sorted(outputs)}
            if kind in ('audio','video'):
                audio=speech.extract(data)
                if audio:result['job']=speech.start(store,'selftest/'+kind+'/'+id+'/'+secrets.token_hex(12)+'/',audio,boto3.client('transcribe'))
            results.append(result)
            event(kind,'selftest',id)
        require(results)
        return results
    failures=[]
    for entry in event_batch['Records']:
        try:
            require(entry['eventSourceARN']==os.environ['SOURCE_ARN'])
            msg=json.loads(entry['body'])
            status=store.work(kind,msg)
            event(kind,status,msg['id'])
        except Exception as err:
            import traceback
            frame=traceback.extract_tb(err.__traceback__)
            line=next((f.lineno for f in reversed(frame) if f.filename.endswith('pipeline.py')),0)
            print(json.dumps({'kind':kind,'status':'failed','line':line,'operation':getattr(err,'operation_name',''),'code':getattr(err,'response',{}).get('Error',{}).get('Code',type(err).__name__)}))
            failures.append({'itemIdentifier':entry['messageId']})
    return {'batchItemFailures':failures}
