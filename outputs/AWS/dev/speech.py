"""AWS Transcribe with anonymous labels. Names are owner-reviewed metadata only."""
import json,os,re,subprocess
import imageio_ffmpeg

def extract(data):
    p=subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-protocol_whitelist','pipe','-i','pipe:0','-map','0:a:0','-vn','-ac','1','-ar','16000','-f','flac','pipe:1'],input=data,capture_output=True,timeout=45)
    if p.returncode and b'matches no streams' in p.stderr:return None
    if p.returncode or not p.stdout:raise ValueError('audio extraction failed')
    return p.stdout

def start(store,prefix,audio,client):
    # Unique prefix per run. Only the video role writes this location.
    key=prefix+'speech.flac'
    store.put(key,audio)
    job='pg-dev-'+('audio-' if '/audio/' in prefix else 'video-')+prefix.split('/')[-2]
    client.start_transcription_job(TranscriptionJobName=job,Media={'MediaFileUri':f's3://{store.bucket}/{key}'},MediaFormat='flac',LanguageCode='en-US',Settings={'ShowSpeakerLabels':True,'MaxSpeakerLabels':10},OutputBucketName=store.bucket,OutputKey=prefix+'transcript.json',OutputEncryptionKMSKeyId=store.key)
    return job

def turns(payload):
    results=payload['results']
    mapping={str(w['start_time']):seg['speaker_label'] for seg in (results.get('speaker_labels') or {}).get('segments') or [] for w in seg['items']}
    rows=[]
    for w in results.get('items') or []:
        word=w['alternatives'][0]['content']
        if w['type']=='punctuation':
            if rows:rows[-1]['text']+=word
            continue
        label=w.get('speaker_label') or mapping.get(str(w['start_time']),'')
        who='Speaker '+str(1+int(label[4:])) if re.fullmatch(r'spk_\d+',label) else 'Unassigned'
        start,end=float(w['start_time']),float(w['end_time'])
        if not rows or rows[-1]['speaker']!=who or start-rows[-1]['end']>2:
            rows.append(dict(speaker=who,start=start,end=end,text=word))
        else:
            rows[-1]['text']+=' '+word;rows[-1]['end']=end
    return rows

def complete(store,detail,client):
    name=detail['TranscriptionJobName']
    if not re.fullmatch(r'pg-dev-(?:audio-|video-)?[0-9a-f]{24}',name):raise ValueError('job id')
    job=client.get_transcription_job(TranscriptionJobName=name)['TranscriptionJob']
    if job['TranscriptionJobStatus']!='COMPLETED': raise ValueError('transcription failed')
    uri=job['Media']['MediaFileUri']
    match=re.fullmatch('s3://'+re.escape(store.bucket)+r'/((?:derived|selftest)/'+os.environ['KIND']+r'/([A-F0-9]{8,32})/'+name[-24:]+r'/)speech.flac',uri)
    if not match: raise ValueError('job mismatch')
    prefix,id=match.groups()
    obj=store.s3.get_object(Bucket=store.bucket,Key=prefix+'transcript.json')
    if obj.get('SSEKMSKeyId')!=store.key or obj['ContentLength']>8*1024**2:raise ValueError('unsafe result')
    payload=json.loads(obj['Body'].read())
    if payload['jobName']!=name:raise ValueError('wrong output')
    rows=turns(payload)
    version=store.put(prefix+'speakers.json',json.dumps({'reviewRequired':True,'turns':rows}).encode())
    if prefix.startswith('derived/'):
        store.table.update_item(Key={'id':id},UpdateExpression='SET #s=:r, speakersVersion=:v',ConditionExpression='#s=:p AND prefixKey=:k',ExpressionAttributeNames={'#s':'status'},ExpressionAttributeValues={':r':'REVIEW',':v':version,':p':'TRANSCRIBING',':k':prefix})
    return {'id':id,'turns':len(rows),'speakers':len(set(r['speaker'] for r in rows))}
