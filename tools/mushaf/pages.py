# Official KFGQPC Hafs 3.0 docx -> pages of lines of tokens
import sys,zipfile,re,json
AR='٠١٢٣٤٥٦٧٨٩'
x=zipfile.ZipFile(sys.argv[1]).read('word/document.xml').decode('utf-8')
body=x[x.index('<w:body>'):]
pages=[[[]]]  # pages -> lines -> text chunks
def newline():
    pages[-1].append([])
for m in re.finditer(r'<w:p[ >]|</w:p>|<w:br[^>]*/>|<w:t(?: [^>]*)?>([^<]*)</w:t>|<w:t/>',body):
    t=m.group(0)
    if t.startswith('<w:br'):
        if 'type="page"' in t: pages.append([[]])
        else: newline()
    elif t=='</w:p>': newline()
    elif m.group(1) is not None: pages[-1][-1].append(m.group(1))
out=[]
for pi,pg in enumerate(pages,1):
    lines=[''.join(l).strip() for l in pg]
    lines=[l for l in lines if l]
    out.append(lines)
print('pages',len(out)); 
from collections import Counter
print(Counter(len(p) for p in out).most_common(6))
json.dump(out,open(sys.argv[2],'w',encoding='utf-8'),ensure_ascii=False,indent=0)
