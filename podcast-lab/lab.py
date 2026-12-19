import sys,re,time,urllib.request,subprocess,collections,xml.etree.ElementTree as ET
sys.path.insert(0,'podcast-lab')
from mp3 import frames
import os
UA='PodcastPlayer/4 (Android)'
def get(u):
    r=urllib.request.urlopen(urllib.request.Request(u,headers={'User-Agent':UA}),timeout=120);return r.read(),r.geturl(),r.headers
ET_=ET.fromstring(get(__import__('json').loads(get('https://itunes.apple.com/lookup?id=1073226719&entity=podcast')[0])['results'][0]['feedUrl'])[0])
def hms(s): return '%d:%04.1f'%(s//60,s%60)
def runs(A,B):
    ha=[f[0] for f in A];hb=[f[0] for f in B];K=8
    ib=collections.defaultdict(list)
    for j in range(len(hb)-K): ib[tuple(hb[j:j+K])].append(j)
    i=0;res=[];lastj=0
    while i<len(ha)-K:
        c=[j for j in ib.get(tuple(ha[i:i+K]),[]) if j>=lastj]
        if not c: i+=1;continue
        j=c[0];n=0
        while i+n<len(ha) and j+n<len(hb) and ha[i+n]==hb[j+n]: n+=1
        if n>=38: res.append((i,j,n)); lastj=j+n
        i+=n
    return res
for k,it in enumerate(ET_.iter('item')):
    if k>=4: break
    u=it.find('enclosure').get('url');d=it.findtext('{http://www.itunes.com/dtds/podcast-1.0.dtd}duration')
    print('\n=== ',it.findtext('title')[:60],'| feed duration',d,'| enclosure length',it.find('enclosure').get('length'),'|',[c.tag.split('}')[-1] for c in it if 'podcastindex' in c.tag or 'psc' in c.tag])
    copies=[]
    for n in range(3):
        b,url,h=get(u);f=[x for x in frames(b) if x[0]!='ID3'];ids=[x for x in frames(b) if x[0]=='ID3']
        T=sum(x[1] for x in f);copies.append(f)
        open(f'/tmp/e{k}_{n}.mp3','wb').write(b)
        print(f'copy {n}: {len(b)} bytes, {len(f)} frames, {hms(T)}, ID3 {len(ids)}, host {url.split("/")[2]}, etag {h.get("ETag")}')
        # head types and bit reservoir restarts
        t=0;last=None;seg=[]
        for x in f:
            if x[3][:2]+x[3][3:]!=last or x[4]: seg.append((hms(t),x[3],'TAG' if x[4] else ''));last=x[3][:2]+x[3][3:]
            t+=x[1]
        print('  header changes',len(seg),seg[:14])
        t=0;z=[];pre=-9
        for q,x in enumerate(f):
            if x[2]==0 and q-pre>38: z.append(hms(t))
            if x[2]==0: pre=q
            t+=x[1]
        print('  reservoir restarts',len(z),z[:40])
        time.sleep(4 if n==0 else 40)
    for a,b in((0,1),(0,2),(1,2)):
        A,B=copies[a],copies[b];r=runs(A,B);fd=A[100][1]
        print(f'copies {a}/{b}: same frames {sum(x[2] for x in r)/len(A):.3f}; same runs (start in a, start in b, length):',[(hms(i*fd),hms(j*fd),hms(n*fd)) for i,j,n in r][:30])
    sys.stdout.flush()
