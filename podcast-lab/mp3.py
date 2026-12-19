import hashlib
BR={1:[0,32,40,48,56,64,80,96,112,128,160,192,224,256,320],2:[0,8,16,24,32,40,48,56,64,80,96,112,128,144,160]}
SR={3:[44100,48000,32000],2:[22050,24000,16000],0:[11025,12000,8000]}
def frames(b):
    i=0;n=len(b);out=[]
    while i+4<n:
        if b[i:i+3]==b'ID3':
            s=(b[i+6]<<21)|(b[i+7]<<14)|(b[i+8]<<7)|b[i+9]; out.append(('ID3',i)); i+=10+s; continue
        if b[i]==0xff and b[i+1]&0xe0==0xe0:
            v=(b[i+1]>>3)&3;l=(b[i+1]>>1)&3;br=b[i+2]>>4;sr=(b[i+2]>>2)&3
            if v!=1 and l==1 and 0<br<15 and sr<3:
                k=1 if v==3 else 2;rate=SR[v][sr];size=(144 if v==3 else 72)*BR[k][br]*1000//rate+((b[i+2]>>1)&1)
                crc=0 if b[i+1]&1 else 2; h=i+4+crc
                mdb=(b[h]<<1|b[h+1]>>7) if v==3 else b[h]
                tag=b[i:i+size]; x=b'Xing' in tag[:60] or b'Info' in tag[:60]
                out.append((hashlib.md5(b[i:i+size]).digest()[:8],(1152 if v==3 else 576)/rate,mdb,b[i+1:i+4].hex(),x,i)); i+=size; continue
        i+=1
    return out
