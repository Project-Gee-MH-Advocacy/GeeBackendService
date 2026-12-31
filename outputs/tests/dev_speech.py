"""Opt-in live speaker test with the fictional dialogue's audio track."""
import sys,json,secrets,boto3,time
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'AWS/dev'))
from integration import configure
from pipeline import FIXTURES,digest,require
from speech import extract,start

def run():
    store=configure()
    data=(Path(__file__).parent/'fictional/dialogue.mp4').read_bytes()
    sha=digest(data)
    require(FIXTURES.get(sha)=='dialogue.mp4')
    prefix='selftest/audio/'+sha[:8].upper()+'/'+secrets.token_hex(12)+'/'
    client=boto3.client('transcribe')
    name=start(store,prefix,extract(data),client)
    for attempt in range(80):
        state=client.get_transcription_job(TranscriptionJobName=name)['TranscriptionJob']['TranscriptionJobStatus']
        require(state!='FAILED')
        if state=='COMPLETED':
            try:obj=store.s3.get_object(Bucket=store.bucket,Key=prefix+'speakers.json')
            except store.s3.exceptions.NoSuchKey:pass
            else:
                require(obj['SSEKMSKeyId']==store.key and obj['VersionId'])
                out=json.load(obj['Body'])
                labels=set(r['speaker'] for r in out['turns'])
                require(out['reviewRequired'] and len(labels)>=2 and 'Unassigned' not in labels)
                require(all(t['end']>t['start']>=0 and t['text'] for t in out['turns']))
                print('Audio worker returned',len(labels),'distinct speaker labels and verified timestamps')
                return
        time.sleep(4)
    raise TimeoutError()
if __name__=='__main__':run()
