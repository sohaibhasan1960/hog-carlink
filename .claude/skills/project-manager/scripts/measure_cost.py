"""كلفة كل نموذج من سجلات المحادثات على الجهاز، مكافئة لأسعار الواجهة البرمجية (29/12/2026)، لا فاتورة.
python measure_cost.py <جزء من اسم مجلد المشروع باللاتينية، مثل hog-carlink> [عدد الأيام=1]"""
import json,glob,os,sys,time,collections
from datetime import datetime,timedelta,timezone
sys.stdout.reconfigure(encoding='utf-8');sys.stderr.reconfigure(encoding='utf-8')
if len(sys.argv)<2: sys.exit(__doc__)
days=float(sys.argv[2]) if len(sys.argv)>2 else 1
since=datetime.now(timezone.utc)-timedelta(days=days);iso=since.strftime('%Y-%m-%dT%H:%M')
# إدخال، حفظ 5 دقائق، حفظ ساعة، قراءة محفوظ، كتابة. حدّثها من صفحة الأسعار الرسمية.
P={'opus-5-6':(4,5,8,.2,20),'sonnet-5-6':(2,2.5,4,.1,10),'fable-5-2':(8,10,16,.2,40),'haiku-5-5':(.5,.625,1,.05,2.5)}  # هايكو بسعره الأعلى (فوق 100 ألف)، فالرقم حد أعلى
C=collections.defaultdict(lambda:[0,0.,0.,0.,0.]);S=collections.Counter();seen=set();unk=collections.Counter()
for f in glob.glob(os.path.expanduser('~/.claude/projects/*/**/*.jsonl'),recursive=True):
    if sys.argv[1].lower() not in f.lower() or os.path.getmtime(f)<since.timestamp(): continue
    t=''
    for l in open(f,encoding='utf-8',errors='ignore'):
        if '"usage"' not in l and '-title"' not in l: continue
        try:d=json.loads(l)
        except ValueError: continue
        if d.get('type') in('custom-title','ai-title'): t=d.get('customTitle') or d.get('aiTitle') or t
        m=d.get('message')
        if not isinstance(m,dict) or not m.get('usage') or d.get('timestamp','')<iso or m.get('id') in seen: continue
        seen.add(m.get('id'));k=next((x for x in P if x in m.get('model','')),None)
        if not k: unk[m.get('model')]+=1;continue
        p=P[k];u=m['usage'];c=u.get('cache_creation') or {}
        a,b=c.get('ephemeral_5m_input_tokens',0),c.get('ephemeral_1h_input_tokens',0)
        if not a+b:a=u.get('cache_creation_input_tokens',0) or 0
        v=[u.get('input_tokens',0)*p[0]/1e6,(a*p[1]+b*p[2])/1e6,(u.get('cache_read_input_tokens',0) or 0)*p[3]/1e6,u.get('output_tokens',0)*p[4]/1e6]
        C[k][0]+=1
        for i in range(4):C[k][i+1]+=v[i]
        S[(t or os.path.basename(f)[:8],k)]+=sum(v)
T=sum(sum(v[1:]) for v in C.values())
if not T: sys.exit('لا سجلات بهذا الاسم في هذه المدة.')
print(f'المجموع المكافئ: {T:.0f}$ في آخر {days:g} يوم')
for k,v in C.items():print(f'{k}: {sum(v[1:])/T:.0%} | خطوات {v[0]} | حفظ {v[2]:.0f}$ | إعادة قراءة {v[3]:.0f}$ | كتابة {v[4]:.0f}$')
print('الأعلى كلفة:')
for (t,k),v in S.most_common(8):print(f'  {v:.0f}$ {k} | {t}')
if unk:print('نماذج بلا سعر:',dict(unk))
