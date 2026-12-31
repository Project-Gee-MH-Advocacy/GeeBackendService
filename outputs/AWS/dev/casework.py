"""Fictional review workstation. Invoked only after the server's live session checks."""
from pathlib import Path
import base64,io,json,os,secrets,time
from decimal import Decimal
from pipeline import FIXTURES,require,digest,SCOPES,MATTERS,now
from media import process,COLORS
from integration import configure

class Desk:
    def __init__(self,workspace):
        self.s=configure()
        self.name=workspace

    def rows(self):
        args=dict(ConsistentRead=True,FilterExpression='desk=:d',ExpressionAttributeValues={':d':self.name})
        while True:
            result=self.s.table.scan(**args)
            yield from result['Items']
            if not result.get('LastEvaluatedKey'):break
            args['ExclusiveStartKey']=result['LastEvaluatedKey']

    def get(self,id):
        r=self.s.get(id.upper())
        require(r and r.get('desk')==self.name and r['sha'] in FIXTURES)
        return r

    def read(self,key,version):
        obj=self.s.s3.get_object(Bucket=self.s.bucket,Key=key,VersionId=version)
        require(obj['SSEKMSKeyId']==self.s.key and obj['ServerSideEncryption']=='aws:kms'
                and obj['VersionId']==version and obj['ContentLength']<=16*1024**2)
        return obj['Body'].read()

    def intake(self,sha):
        require(sha in FIXTURES)
        name=FIXTURES[sha]
        root=Path(__file__).resolve().parents[2]/'tests'
        data=(root/name if name.endswith('.pdf') else root/'fictional'/name).read_bytes()
        require(digest(data)==sha)
        r=self.s.intake(data,'Contemporaneous Evidence',['Medical'],'SELF','Fictional DEV intake pending owner review.',desk=self.name)
        return r['id'].lower()

    def poll(self,job):
        r=self.get(job)
        if r['status']=='SCAN':
            try:self.s.route(r['id'],r['version'])
            except PermissionError:
                tags=self.s.s3.get_object_tagging(Bucket=self.s.bucket,Key='intake/'+r['id'],VersionId=r['version'])['TagSet']
                if any(x['Key']=='GuardDutyMalwareScanStatus' and x['Value']!='NO_THREATS_FOUND' for x in tags):
                    return {'status':'QUARANTINED'}
        return {'status':r['status'],'output':self.output(r) if r['status']=='REVIEW' else None}

    def output(self,r):
        def load(name,v):return json.loads(self.read(r['prefixKey']+name,v))
        data=load('metadata.json',r['outputs']['metadata.json'])
        data['kind']=r['kind']
        data['turns']=load('speakers.json',r['speakersVersion'])['turns'] if r.get('speakersVersion') else []
        return data

    def decide(self,job,action):
        require(action in ('reject','defer'))
        r=self.get(job)
        require(r['status']=='REVIEW')
        self.s.table.update_item(Key={'id':r['id']},UpdateExpression='SET #s=:s, positionNs=:p',
          ConditionExpression='#s=:ready',ExpressionAttributeNames={'#s':'status'},
          ExpressionAttributeValues={':s':'REJECTED' if action=='reject' else 'REVIEW',':ready':'REVIEW',':p':time.time_ns()})
        return True

    def save(self,record,actor,job=None):
        require(actor and record['matters'] and set(record['matters'])<=set(MATTERS) and record['category'] in COLORS)
        require(all(set(record['matters'])<=set(SCOPES.get(role,())) for role in record['roles']))
        current=self.get(job or record['id'])
        if job:
            require(current['draft'] and current['status']=='REVIEW' and record['seq']==0)
            record['id']=secrets.token_hex(4).upper()
            record['approval']['actor']=actor
            record['approval']['stamp']=now()
        else:
            require(current['status'] in ('APPROVED','DELETED') and record['seq']==current['seq']+1)
        source=current['id'] if job else current['job']
        raw=self.s.original({**current,'id':source})
        output=self.output(current)
        names=record.get('speakers',{})
        require(isinstance(names,dict) and set(names)<={t['speaker'] for t in output['turns']})
        require(all(any(p['key']==v for p in record['people']) for v in names.values()))
        record['updated']=now()
        record['output']=output
        deleted=not record.get('file')
        r={**current,**{k:record[k] for k in ['id','seq','created','event','updated','category','matters','description','reporter']},
           'sortDate':record['event'] or 'UNKNOWN','status':'DELETED' if deleted else 'APPROVED','draft':False,
           'job':source,'people':[p['key'] for p in record['people']],'approval':record['approval'],'roleScopes':record['roles']}
        if deleted:r.pop('timeline',None)
        else:r['timeline']='approved'
        files,meta=process(r['kind'],raw,r)
        record['pageUIDs']=r['pageUIDs']=meta['pageUIDs']
        output['pageUIDs']=r['pageUIDs']
        prefix='approved/'+r['id']+'/'+secrets.token_hex(16)+'/'
        r['copyKey']=prefix+'copy.pdf'
        r['copyVersion']=self.s.put(r['copyKey'],files['copy.pdf'])
        r['snapshot']=prefix+'record.json'
        r['snapshotVersion']=self.s.put(r['snapshot'],json.dumps(record).encode())
        table=self.s.table.name
        put=dict(TableName=table,Item=r,ConditionExpression='attribute_not_exists(id)')
        if job:
            op={'Update':dict(TableName=table,Key={'id':source},UpdateExpression='SET #s=:a, asset=:id',
                ConditionExpression='#s=:r AND #v=:v',ExpressionAttributeNames={'#s':'status','#v':'version'},
                ExpressionAttributeValues={':a':'APPROVED',':id':r['id'],':r':'REVIEW',':v':current['version']})}
        else:
            put.update(ConditionExpression='seq=:prior',ExpressionAttributeValues={':prior':current['seq']})
            history={**current,'id':r['id']+'#'+str(current['seq']),'status':'HISTORY'}
            history.pop('timeline',None)
            op={'Put':dict(TableName=table,Item=history,ConditionExpression='attribute_not_exists(id)')}
        self.s.table.meta.client.transact_write_items(TransactItems=[{'Put':put},op])
        return record

    def hydrate(self):
        records=[];jobs=[]
        for r in self.rows():
            if r['draft'] and r['status'] in ('SCAN','QUEUED','TRANSCRIBING','REVIEW'):
                jobs.append(dict(job=r['id'].lower(),sha=r['sha'],stamp=int(r['positionNs'])))
            if not r['draft'] and r['status'] in ('APPROVED','DELETED','HISTORY'):
                records.append(json.loads(self.read(r['snapshot'],r['snapshotVersion'])))
        return dict(records=sorted(records,key=lambda x:x['seq']),jobs=sorted(jobs,key=lambda x:x['stamp']))

    def inline(self,id,seq,role,page=0):
        r=self.get(id)
        if r['draft']:
            require(role=='admin' and r['status']=='REVIEW')
        else:
            require(r['status']=='APPROVED' and seq==r['seq'])
            require(role=='admin' or (role in r['roleScopes'] and r['matters'] and set(r['matters'])<=set(SCOPES.get(role,()))))
        if r['kind'] in ('image','text'):
            import pypdfium2 as pdf
            body=self.read(r['prefixKey']+'copy.pdf',r['outputs']['copy.pdf']) if r['draft'] else self.read(r['copyKey'],r['copyVersion'])
            buf=io.BytesIO()
            with pdf.PdfDocument(body) as doc:
                require(0<=page<len(doc))
                doc[page].render(scale=1.6).to_pil().save(buf,format='PNG')
            body=buf.getvalue()
        else:body=self.s.original({**r,'id':r.get('job',r['id'])})
        return base64.b64encode(body).decode()

    def index(self,role):
        """Use the sparse timeline for candidates, then recheck current grant and revision."""
        args=dict(IndexName='Timeline',KeyConditionExpression='timeline=:a',ExpressionAttributeValues={':a':'approved'},ProjectionExpression='id')
        ids={}
        while True:
            page=self.s.table.query(**args)
            hits=page['Items']
            for i in range(0,len(hits),100):
                table=self.s.table.name
                query={table:dict(Keys=hits[i:i+100],ConsistentRead=True,
                    ProjectionExpression='id,desk,#s,matters,roleScopes,seq',ExpressionAttributeNames={'#s':'status'})}
                for attempt in range(4):
                    response=self.s.table.meta.client.batch_get_item(RequestItems=query)
                    for row in response['Responses'].get(table,[]):
                        if row.get('desk')!=self.name or row.get('status')!='APPROVED':continue
                        if role=='admin' or (row.get('matters') and role in row.get('roleScopes',[]) and set(row['matters'])<=set(SCOPES.get(role,()))):
                            ids[row['id']]=int(row['seq'])
                    query=response.get('UnprocessedKeys')
                    if not query:break
                    time.sleep(.1*(2**attempt))
                require(not query)
            if not page.get('LastEvaluatedKey'):return ids
            args['ExclusiveStartKey']=page['LastEvaluatedKey']
