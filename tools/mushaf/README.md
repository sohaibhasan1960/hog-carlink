# Разметка мусхафа из текста Хафс 3.0 Комплекса короля Фахда (ADR 0078)

Эталон: https://qurancomplex.gov.sa/fonts/hafs, пакет `hafs-3.0.zip` (SHA-256 `db6329e4…5c29`, как на странице).
Пакет в репозиторий не кладётся. Из него берутся только номера страниц и строк и сверка слов.

```
python -I -X utf8 -c "import zipfile,re,sys;x=zipfile.ZipFile(sys.argv[1]).read('word/document.xml').decode();open(sys.argv[2],'w',encoding='utf-8').write('\n'.join(''.join(re.findall(r'<w:t[^>]*>([^<]*)</w:t>',p)) for p in re.findall(r'<w:p[ >].*?</w:p>',x,re.S)))" "KFGQPC Hafs V30.docx" paras.txt
python -I -X utf8 tools/mushaf/parse.py paras.txt ref.json            # 114 сур, 6236 аятов, басмалы
python -I -X utf8 tools/mushaf/pages.py "KFGQPC Hafs V30.docx" pages.json   # 604 страницы по строкам
python -I -X utf8 tools/mushaf/gen_layout.py pages.json ref.json android/app/src/main/assets/mushaf/hafs.tsv layout.txt
python -I -X utf8 tools/mushaf/cmp_hafs.py ref.json android/app/src/main/assets/mushaf/hafs.tsv diff.json
```

`gen_layout.py` сверяет каждое слово каждой строки с `hafs.tsv` (с учётом кодировки шрифта 0.18) и пишет `layout.txt`
и `layout.txt.pages.json` (страница каждого аята: столбец page в `hafs.tsv` и START в `QuranPages.kt`).
