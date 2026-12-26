"""Tests the page engine in headless Chromium at the Palma's size. Usage: browser-python pages.py <work dir>"""
import json, pathlib, sys
from playwright.sync_api import sync_playwright

work = pathlib.Path(sys.argv[1]).resolve()
js = (pathlib.Path(__file__).parent.parent / "assets/reader.js").read_text()
css = (work / "style.css").read_text()
paras = "".join(f'<p>Paragraph {i} begins. ' + f'Words of number {i} flow along <i>quietly</i> here. ' * 9 + '</p>' for i in range(1, 121))
(work / "made.xhtml").write_text(
    '<html xmlns="http://www.w3.org/1999/xhtml" lang="en"><head><title>t</title></head><body><h1>Title</h1><div>'
    + paras + '</div><p id="end">The very last line.</p><p><a href="made.xhtml#end">link</a></p></body></html>')
fails = []


def check(name, ok, info=""):
    if not ok:
        fails.append(name)
        print("FAIL", name, info)


def opened(page, file, **o):
    page.goto(file.as_uri())
    page.evaluate(js)
    page.evaluate("o => PR.open(o)", {"css": css, "w": 439, "h": 830, **o})
    page.wait_for_function("PR.ready() !== null")
    return page.evaluate("PR.ready()")


with sync_playwright() as p:
    b = p.chromium.launch()
    # 824 x 1648 at 300 dpi; 1.875 gives a fractional width, the case where columns can drift.
    ctx = b.new_context(viewport={"width": 439, "height": 830}, device_scale_factor=1.875, is_mobile=True, has_touch=True)
    page = ctx.new_page()
    made = work / "made.xhtml"

    s = opened(page, made)
    check("many pages", s["pages"] > 15, s)
    first = page.evaluate("document.querySelector('h1').getBoundingClientRect().left")
    page.evaluate("PR.next()")
    check("turning really moves the page", abs(first - page.evaluate("document.querySelector('h1').getBoundingClientRect().left") - 439) < 1)
    page.evaluate("PR.prev()")
    seen, offsets = 1, [page.evaluate("PR.where().offset")]
    while page.evaluate("PR.next()"):
        seen += 1
        offsets.append(page.evaluate("PR.where().offset"))
    check("walks every page", seen == s["pages"], (seen, s))
    check("offsets grow", offsets == sorted(set(offsets)), offsets)
    check("last page has the end", page.evaluate("(()=>{const r=document.getElementById('end').getBoundingClientRect();return r.left>=0&&r.right<=440})()"))
    check("text stays inside the screen", page.evaluate("[...document.querySelectorAll('p')].every(p => p.getClientRects()[0].width <= 439)"))
    for k in (0, 3, 9, len(offsets) - 1):
        check(f"returns to page {k}", opened(page, made, offset=offsets[k])["page"] == k)
    opened(page, made, offset=offsets[9])
    before = page.evaluate("PR.textAt(PR.where().offset, 30)")
    page.evaluate("a => PR.restyle(a[0], 439, 830, a[1])", [css.replace("line-height:1.500", "line-height:2.000"), offsets[9]])
    o = page.evaluate("PR.where().offset")
    check("restyle keeps the place", o <= offsets[9] and offsets[9] - o < 1600, (o, offsets[9], before))

    s = opened(page, made, path="/div[1]/p[60]/text()[1].5")
    check("KOReader position exact", s["exact"], s)
    check("KOReader paragraph on screen", page.evaluate("(()=>{const r=document.querySelectorAll('div p')[59].getClientRects();return [...r].some(q=>q.left>=-1&&q.left<439)})()"))
    check("KOReader bad position is approximate", not opened(page, made, path="/div[1]/section[9]/p[2]")["exact"])
    n = page.evaluate("(()=>{const t=document.body.textContent,i=t.indexOf('Paragraph 77 ');return t.slice(0,i).replace(/\\s/g,'').length})()")
    opened(page, made, chars=n)
    check("search hit on screen", page.evaluate("(()=>{const r=document.querySelectorAll('div p')[76].getClientRects()[0];return r.left>=-1&&r.left<439})()"))
    s = opened(page, made, last=True)
    check("opens on last page", s["page"] == s["pages"] - 1, s)
    check("anchor", page.evaluate("PR.anchor('end').page") == s["pages"] - 1)

    s1 = opened(page, made, bold=True, offset=offsets[5])
    check("bold starts keep the place", abs(s1["page"] - 5) <= 1, s1)
    opened(page, made, bold=True)
    xy = page.evaluate("(()=>{const r=document.querySelector('i').getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2]})()")
    check("word across bold pieces", page.evaluate("p => PR.word(p[0],p[1])", xy) == "quietly", page.evaluate("p => PR.word(p[0],p[1])", xy))
    page.screenshot(path=str(work / "bold.png"))
    opened(page, made, last=True)
    xy = page.evaluate("(()=>{const r=document.querySelector('a').getBoundingClientRect();return [r.left+3,r.top+5]})()")
    check("link", page.evaluate("p => PR.link(p[0],p[1])", xy).endswith("#end"))

    # Two publishers, one look: different base sizes, units and margins must give the same page.
    looks = []
    for i, (extra, cls) in enumerate([("", ""), ("body{font-size:13px;margin:8%} .t{font-size:0.8em;margin:1em 2em;text-align:left} .w{padding:0 30px}", "t")]):
        f = work / f"pub{i}.xhtml"
        f.write_text('<html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title><style>' + extra + '</style></head><body><div class="w"><h2 style="text-align:center">Head</h2>'
                     + "".join(f'<p class="{cls}">' + "The same words on every page of the book. " * 8 + "</p>" for _ in range(30))
                     + '<p style="text-align:center" id="mid">* * *</p></div></body></html>')
        s = opened(page, f, even=True)
        looks.append(page.evaluate("""(()=>{const p=document.querySelectorAll('p')[3],r=p.getClientRects()[0],c=getComputedStyle(p);
            return {size:c.fontSize,width:Math.round(r.width),align:c.textAlign,indent:c.textIndent,middle:getComputedStyle(document.getElementById('mid')).textAlign}})()"""))
    check("different publishers look the same", looks[0] == looks[1], looks)
    check("scene breaks stay centred", looks[1]["middle"] == "center", looks)

    # Odd chapters must open, show something and turn normally.
    def odd(name, body, head="", attrs=""):
        f = work / f"odd-{name}.xhtml"
        f.write_text(f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title>{head}</head><body {attrs}>{body}</body></html>', encoding="utf-8")
        s = opened(page, f, even=True)
        n = 1
        while page.evaluate("PR.next()"):
            n += 1
        check(f"{name}: walks every page", n == s["pages"], (n, s))
        check(f"{name}: is visible", page.evaluate("getComputedStyle(document.documentElement).visibility") == "visible")
        check(f"{name}: has a place", page.evaluate("PR.where().offset") >= 0)
        return s

    check("empty chapter is one page", odd("empty", "")["pages"] == 1)
    check("picture-only chapter is one page", odd("picture", '<div><svg xmlns="http://www.w3.org/2000/svg" width="1600" height="2400" viewBox="0 0 16 24"><rect width="16" height="24"/></svg></div>')["pages"] == 1)
    check("a picture page is centred", page.evaluate("(()=>{const r=document.querySelector('svg').getBoundingClientRect();return Math.abs(r.top-(830-r.bottom))<3&&Math.abs(r.left-(439-r.right))<3})()"),
          page.evaluate("JSON.stringify(document.querySelector('svg').getBoundingClientRect())"))
    check("one huge paragraph", odd("wall", "<p>" + "word " * 9000 + "</p>")["pages"] > 20)
    odd("long word", "<p>" + "a" * 5000 + "</p>")
    odd("wide table", "<table><tr>" + "".join(f"<td>column {i} text</td>" for i in range(30)) + "</tr></table><p>after</p>")
    odd("fixed heights", '<div style="height:100vh;overflow:hidden;position:absolute;width:2000px"><p>' + "text here " * 900 + "</p></div>")
    odd("vertical japanese", "<p>" + "\u65e5\u672c\u8a9e\u306e\u6587\u7ae0\u3002" * 600 + "</p>", '<style>html,body{writing-mode:vertical-rl}</style>')
    rtl = "<p>" + "\u05e9\u05dc\u05d5\u05dd \u05e2\u05d5\u05dc\u05dd " * 1500 + "</p>"
    check("right-to-left book has pages", odd("right to left", rtl, "", 'dir="rtl"')["pages"] > 5)
    opened(page, work / "odd-right to left.xhtml", even=True)
    check("right-to-left text stays so", page.evaluate("getComputedStyle(document.querySelector('p')).direction") == "rtl")
    check("right-to-left starts on screen", page.evaluate("(()=>{const r=document.querySelector('p').getClientRects()[0];return r.left>=-1&&r.right<=440})()"))
    check("a bad link target still opens", page.evaluate("PR.anchor('no-such-place').page") == 0)
    s = opened(page, made, path="/div[1]/p[2]/text()[1].99999")
    check("KOReader place past the end of its paragraph", s["page"] < 3, s)

    worst_turn = worst_open = 0
    for f in sorted(work.glob("real*")):
        page.goto(f.as_uri())
        page.evaluate(js)
        t = page.evaluate("""css => { const a = performance.now(); PR.open({css, w: 439, h: 830, even: true}); return new Promise(r => { (function w(){
            const s = PR.ready(); s ? r({ms: performance.now() - a, pages: s.pages, kb: document.documentElement.outerHTML.length >> 10}) : setTimeout(w, 2) })() }) }""", css)
        turn = page.evaluate("""() => { let n = 0, worst = 0, sum = 0; for (;;) { const a = performance.now(); const s = PR.next();
            document.body.getBoundingClientRect(); const d = performance.now() - a; if (!s) break; n++; sum += d; worst = Math.max(worst, d) }
            return {n: n + 1, worst, avg: sum / Math.max(1, n)} }""")
        w = page.evaluate("(()=>{const a=performance.now();PR.where();return performance.now()-a})()")
        check(f"{f.name}: walks every page", turn["n"] == t["pages"], (turn, t))
        worst_turn, worst_open = max(worst_turn, turn["worst"]), max(worst_open, t["ms"])
        print(f"{f.name}: {t['kb']} KB, {t['pages']} pages, layout {t['ms']:.0f} ms, turn avg {turn['avg']:.2f} / worst {turn['worst']:.1f} ms, position {w:.1f} ms")
    opened(page, sorted(work.glob("real*"))[0], fraction=0.5)
    page.screenshot(path=str(work / "real.png"))
    print(f"slowest layout {worst_open:.0f} ms, slowest turn {worst_turn:.1f} ms (server CPU; the Palma is slower)")
    b.close()
print("page engine:", "all passed" if not fails else f"{len(fails)} failed")
sys.exit(bool(fails))
