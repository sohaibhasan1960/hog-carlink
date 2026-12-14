import sys,re,json
src,out=sys.argv[1],sys.argv[2]
paras=open(src,encoding='utf-8').read().split('\n')
AR='٠١٢٣٤٥٦٧٨٩'
def num(s): return int(''.join(str(AR.index(c)) for c in s))
suras=[];cur=None
for p in paras:
    p=p.strip()
    if not p: continue
    if p.startswith('سُورَةُ') and '\u06dd' not in p:
        cur={'name':p,'basmala':None,'ayat':{}}; suras.append(cur); continue
    if '\u06dd' not in p and len(p.split())==4:
        cur['basmala']=p; continue
    parts=re.split('\u00a0?\u06dd(['+AR+']+)',p)
    # parts: text, num, text, num, ..., tail
    for i in range(0,len(parts)-1,2):
        t=parts[i].strip(); n=num(parts[i+1])
        assert n not in cur['ayat'], (cur['name'],n)
        cur['ayat'][n]=t
    tail=parts[-1].strip()
    if tail: print('TAIL',cur['name'],repr(tail[:80]))
print('suras',len(suras),'ayat',sum(len(s['ayat']) for s in suras))
for i,s in enumerate(suras,1):
    ks=sorted(s['ayat']); 
    if ks!=list(range(1,len(ks)+1)): print('GAP',i,s['name'])
json.dump([{'name':s['name'],'basmala':s['basmala'],'ayat':[s['ayat'][k] for k in sorted(s['ayat'])]} for s in suras],open(out,'w',encoding='utf-8'),ensure_ascii=False)
