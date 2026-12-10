# Generates the small office/EPUB sample files used as fixtures. Self-written content, CC0.
import zipfile, sys, os
out = sys.argv[1]  # e.g. a scratch folder; copy the results into core/testing/fixtures
os.makedirs(out, exist_ok=True)
W = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
def z(name, entries):
    with zipfile.ZipFile(os.path.join(out, name), 'w', zipfile.ZIP_DEFLATED) as f:
        for k, v in entries.items():
            f.writestr(k, v)
paras = ['Meeting notes', 'Agenda: plan the spring garden, order seeds, fix the fence.', 'Decisions\tOwner', 'Tomatoes and beans on the south side\tEveryone']
doc = f'<w:document {W}><w:body>' + ''.join(f'<w:p><w:r><w:t xml:space="preserve">{p.split(chr(9))[0]}</w:t>' + (f'<w:tab/><w:t>{p.split(chr(9))[1]}</w:t>' if '\t' in p else '') + '</w:r></w:p>' for p in paras) + '</w:body></w:document>'
z('Notes.docx', {'[Content_Types].xml': '<Types/>', 'word/document.xml': doc})
S = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
z('Plants.xlsx', {
    '[Content_Types].xml': '<Types/>',
    'xl/workbook.xml': f'<workbook {S}><sheets><sheet name="Seeds" sheetId="1"/><sheet name="Costs" sheetId="2"/></sheets></workbook>',
    'xl/sharedStrings.xml': f'<sst {S}><si><t>Plant</t></si><si><t>Sow</t></si><si><t>Tomato</t></si><si><t>March</t></si><si><t>Bean</t></si><si><t>May</t></si></sst>',
    'xl/worksheets/sheet1.xml': f'<worksheet {S}><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row><row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2" t="s"><v>3</v></c></row><row r="3"><c r="A3" t="s"><v>4</v></c><c r="B3" t="s"><v>5</v></c></row></sheetData></worksheet>',
    'xl/worksheets/sheet2.xml': f'<worksheet {S}><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Total</t></is></c><c r="B1"><v>42.5</v></c></row></sheetData></worksheet>',
})
chap = lambda t, ps: '<?xml version="1.0" encoding="utf-8"?><!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml"><head><title>' + t + '</title></head><body><h1>' + t + '</h1>' + ''.join(f'<p>{p}</p>' for p in ps) + '</body></html>'
z('Garden Diary.epub', {
    'mimetype': 'application/epub+zip',
    'META-INF/container.xml': '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
    'OEBPS/book.opf': '<package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/" version="3.0"><metadata><dc:title>Garden Diary</dc:title><dc:creator>Sample Author</dc:creator></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/><itemref idref="b"/></spine></package>',
    'OEBPS/a.xhtml': chap('Spring', ['The first warm morning arrived quietly.&nbsp;Birds were back in the hedge, and the soil was finally dry enough to dig.', 'We marked the beds with string and planned where everything would go.']),
    'OEBPS/b.xhtml': chap('Summer', ['By July the beans had climbed past the fence.', 'Evenings were spent watering &amp; picking.']),
})
open(os.path.join(out, 'Broken.docx'), 'wb').write(b'PK\x03\x04 this is not really a zip file')
print('ok')
