import sys,json,re,time,urllib.request,urllib.parse,collections,subprocess,xml.etree.ElementTree as ET,zipfile,io,os
sys.path.insert(0,'podcast-lab')
from mp3 import frames
UA='PodcastPlayer/4 (Android)'
def get(u):
    r=urllib.request.urlopen(urllib.request.Request(u,headers={'User-Agent':UA}),timeout=180);return r.read(),r.geturl()
def hms(s): return '%d:%04.1f'%(s//60,s%60)
from faster_whisper import WhisperModel
W=WhisperModel('base.en',compute_type='int8')
def words(p,at,n=14):
    subprocess.run(['ffmpeg','-v','error','-y','-ss',str(at),'-t',str(n),'-i',p,'-ac','1','-ar','16000','/tmp/x.wav'],check=True)
    t=' '.join(s.text for s in W.transcribe(__import__('numpy').frombuffer(open('/tmp/x.wav','rb').read()[44:],dtype='int16').astype('float32')/32768,language='en')[0]).split()
    return ' '.join(t[:11])
def feed(q):
    r=json.loads(get('https://itunes.apple.com/search?media=podcast&limit=1&country=US&term='+urllib.parse.quote(q))[0])['results'][0]
    return r['collectionName'],ET.fromstring(get(r['feedUrl'])[0])
def look(name,it,k,speech):
    u=it.find('enclosure').get('url');d=it.findtext('{http://www.itunes.com/dtds/podcast-1.0.dtd}duration')
    b,url=get(u);p=f'/tmp/{k}.mp3';open(p,'wb').write(b)
    f=[x for x in frames(b) if x[0]!='ID3'];ids=sum(x[0]=='ID3' for x in frames(b))
    if not f: print(name,'not mp3',url.split('/')[2]);return
    T=sum(x[1] for x in f);t=0;z=[];pre=-99
    for q,x in enumerate(f):
        if x[2]==0:
            if q-pre>38 and q>38: z.append(t)
            pre=q
        t+=x[1]
    b2,_=get(u);same=b2==b
    print(f'\n=== {name} | {(it.findtext("title") or "")[:50]} | feed {d} | real {T:.0f} | {url.split("/")[2]} | cuts {len(z)} | zero-frames {sum(x[2]==0 for x in f)}/{len(f)} | 2nd copy same {same} {len(b)} {len(b2)}')
    if len(z)>60: print('   too many cuts');return
    e=[0]+z+[T]
    for a,c in zip(e,e[1:]): print('  ',hms(a),'len',round(c-a,1),'|',words(p,a) if speech else '')
    sys.stdout.flush()
n,r=feed('pivot new york magazine kara swisher')
P=[x for x in r.iter('item')]
for k,i in enumerate(P[:3]): look('Pivot',i,k,True)
for q in ['The Prof G Pod','Hard Fork New York Times','The Daily New York Times','Planet Money','Acquired','Lex Fridman Podcast','Boekestijn en De Wijk','Maarten van Rossem de podcast','De Dag NPO','The Rest Is Politics','Huberman Lab','Darknet Diaries']:
    try:
        n,r=feed(q);look(n,next(i for i in r.iter('item') if i.find('enclosure') is not None),'o',q[0] not in 'BMD' or 'Da' in q)
    except Exception as x: print('\n===',q,'failed',repr(x)[:150])
# method 3: small on-device model, whole episode
import vosk,wave
z,_=get('https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip');zipfile.ZipFile(io.BytesIO(z)).extractall('/tmp');print('model',len(z))
vosk.SetLogLevel(-1);m=vosk.Model('/tmp/vosk-model-small-en-us-0.15')
pat=re.compile(r"support for (?:this|the|today's|pivot)[\w ']{0,25}|comes from \w+|brought to you by \w+|sponsored? \w+|dot com(?: slash \w+)?|promo code|terms (?:and conditions )?apply|we'll be right back|quick break|welcome back|we're back|\w+ is back|free trial|sign up (?:for|at)|learn more at|wherever you get|percent off")
for k in (0,1):
    subprocess.run(['ffmpeg','-v','error','-y','-i',f'/tmp/{k}.mp3','-ac','1','-ar','16000','/tmp/f.wav'],check=True)
    w=wave.open('/tmp/f.wav');R=vosk.KaldiRecognizer(m,16000);R.SetWords(True);t0=time.time();ws=[]
    while True:
        b=w.readframes(8000)
        if not b: break
        if R.AcceptWaveform(b): ws+=json.loads(R.Result()).get('result',[])
    ws+=json.loads(R.FinalResult()).get('result',[])
    s='';pos=[]
    for x in ws: pos.append((len(s),x['start']));s+=x['word']+' '
    print(f'\nVOSK episode {k}: {len(ws)} words in {time.time()-t0:.0f}s')
    import bisect
    for h in pat.finditer(s): print('  ',hms(pos[bisect.bisect_right([p[0] for p in pos],h.start())-1][1]),h.group())
