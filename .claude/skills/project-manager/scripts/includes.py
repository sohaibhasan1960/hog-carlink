"""هل تشمل المهارة كذا؟  python includes.py "كلمة"   |   فحص الاكتمال: python includes.py --check"""
import os,re,sys
sys.stdout.reconfigure(encoding='utf-8');sys.stderr.reconfigure(encoding='utf-8')
R=os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def norm(t):
    t=re.sub(r'[\u064b-\u0652\u0640]','',t.lower())
    return re.sub('[أإآ]','ا',t).replace('ى','ي').replace('ة','ه')
def files():
    top=os.path.dirname(R)  # كل مهارات المستودع، لا هذه وحدها
    for d,_,fs in os.walk(top):
        for f in fs:
            if f.endswith('.md'): yield os.path.join(d,f)
G=['capa كابا','تكاليف كلفه تكلفه رصيد مصاريف نفقات','خفض توفير تخفيض تقليل نخفض','نموذج نماذج موديل','ابدل تبديل نبدل اختار اختيار نختار','موردين موردون مورد','موظفين موظفون','مخاطر مخاطره','ارتيفاكت artifact','ايزو iso','نسخ backup','احتياطي احتياطيه','استعاده restore','sonnet سونت','opus اوبس','fable فابل فابيل','مصلحه علاقه','تراخيص رخص رخصه ترخيص','امان امن security','تصميم رسم','تسليم اسلم نسلم handover','تجديد تسليم','حمايه خصوصيه','نزاهه integrity','حوكمه governance']
STOP={'في','من','على','عن','و','هل','تشمل','سجلت','متي','بين','كيف','عمل','ما','اداره','مكافحه','هي','the','of'}
def tok(q):
    r=[]
    for w in re.findall(r'[\w.]+',norm(q)):
        w=re.sub('^(وال|بال|لل|ال)','',w)
        if w[0]=='و' and any(w[1:] in g.split() for g in G): w=w[1:]
        if w[0]=='ل' and len(w)>5: w=w[1:]
        if w not in STOP: r.append(next((g.split() for g in G if w in g.split()),[w]))
    return r
def hit(T,t): return bool(T) and all(any(re.search(r'(?<![a-z0-9])'+re.escape(x)+r'(?![0-9])',t) for x in g) for g in T)
def find(q):
    T=tok(q);out=[]
    for p in files():
        rel=os.path.relpath(p,os.path.dirname(R)).replace(os.sep,'/');b=re.sub(r'^---.*?\n---\n','',open(p,encoding='utf-8').read(),flags=re.S)
        for sec in re.split(r'(?m)^(?=#+ )',b):
            L=sec.strip().split('\n');h=L[0].strip('# ')
            if hit(T,norm(h)): out.append((0+(not rel.startswith('project-manager/')),rel,h,next((x for x in L[1:] if x.strip()),'')));continue
            row=next((x for x in L if hit(T,norm(x))),None)
            if row: strong=row.startswith('| ') and hit(T,norm(row.split('|')[1]+(row.split('|')[2] if 'standards' in rel else '')));out.append(((0 if strong else 2)+(not rel.startswith('project-manager/')),rel,h,row))
    return sorted(out,key=lambda x:(x[0],x[1].endswith('index.md'),x[1]))
def check():
    bad=[];idx=open(os.path.join(R,'references','index.md'),encoding='utf-8').read()
    inst=os.path.dirname(R)  # .claude/skills
    for s in os.listdir(inst) if os.path.isdir(inst) else []:
        if s!='project-manager' and os.path.isfile(os.path.join(inst,s,'SKILL.md')) and f'| {s} |' not in idx: bad.append('مهارة في المستودع ليست في الفهرس: '+s)
    own=re.findall(r'^\| ([a-z0-9-]+) \|',idx.split('## ب.')[0],re.M)
    for s in own:
        if not os.path.isfile(os.path.join(inst,s,'SKILL.md')): bad.append('في الفهرس بلا ملف: '+s)
    for f in ('governance','templates','standards','experience','index','hog-carlink'):
        if not os.path.isfile(os.path.join(R,'references',f+'.md')): bad.append('ملف ناقص: '+f)
    for q in ('CAPA','السبب الجذري','النزاهة','9001','27001','37000','31000','42001','25010','22301','OWASP','WCAG','Sonnet','Opus','Fable','Artifact','التسليم','تقرير المساء','القيمة المضافة','الخصوصية','استعادة','بكل اللغات','خفض التكاليف','اعتماد التصميم في أرتيفاكت','إدارة المخاطر','الخصوصية وحماية البيانات','حقوق الملكية والتراخيص','إدارة التغيير','أصحاب المصلحة','ISO 27001','النسخ الاحتياطي','اختيار النموذج','إدارة أصحاب المصلحة','كيف أسلم العمل لمحادثة جديدة','توفير المصاريف','متى أبدل بين أوبس وسونت'):
        if not [x for x in find(q) if x[1].startswith('project-manager/') and not x[1].endswith('index.md')]: bad.append('موضوع بلا شرح في المهارة نفسها: '+q)
    print('\n'.join(bad) or f'سليم: {len(own)} مهارة، وكل المواضيع الإلزامية موجودة.');return bool(bad)
if len(sys.argv)<2: sys.exit(__doc__)
if sys.argv[1]=='--check': sys.exit(check())
r=find(sys.argv[1])
if not r:
    print('لا نتيجة. جرّب كلمتين مرادفتين قبل أن تجيب بـ«لا».');sys.exit(1)
off=[x for x in r if re.search('لم يُجرَ|لا شيء بعد|غير مطبق',x[3])]
print('مذكور على أنه غير مطبق:' if off else 'له قسم أو سطر خاص. افتحه وتأكد منه:' if r[0][0]<2 else 'مذكور فقط، بلا قسم خاص:')
r=off+[x for x in r if x not in off]
for g,p,h,e in r[:9]: print(f'- {p} | {h}\n    {e.strip()[:170]}')
if len(r)>9: print(f'... و{len(r)-9} موضعًا آخر')
