import sys,json,unicodedata,collections
ref=json.load(open(sys.argv[1],encoding='utf-8')); tsv=sys.argv[2]
app={}
for l in open(tsv,encoding='utf-8'):
    c=l.rstrip('\n').split('\t'); app[(int(c[1]),int(c[2]))]=c[7]
print('app ayat',len(app))
exact=0; diffs=[]
for s,su in enumerate(ref,1):
    for a,t in enumerate(su['ayat'],1):
        x=app.get((s,a))
        if x is None: diffs.append((s,a,'MISSING','')); continue
        if x==t: exact+=1
        else: diffs.append((s,a,t,x))
extra=[k for k in app if k[0]>len(ref) or k[1]>len(ref[k[0]-1]['ayat'])]
print('exact',exact,'diff',len(diffs),'extra',extra)
cc=collections.Counter()
import difflib
for s,a,t,x in diffs:
    sm=difflib.SequenceMatcher(None,t,x,autojunk=False)
    for op,i1,i2,j1,j2 in sm.get_opcodes():
        if op!='equal': cc[(op,' '.join('%04X'%ord(c) for c in t[i1:i2]),' '.join('%04X'%ord(c) for c in x[j1:j2]))]+=1
for k,v in cc.most_common(40): print(v,k)
json.dump(diffs,open(sys.argv[3],'w',encoding='utf-8'),ensure_ascii=False)
