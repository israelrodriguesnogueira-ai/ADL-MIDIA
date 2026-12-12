"""AION desktop, preview somente leitura. Python 3.10+, Pillow, Playwright,
Chromium (playwright install chromium), Liberation Sans para teste e Tesseract (eng no PATH). Execute python aion_web.py --test
ou python aion_web.py Amazon. Login manual em janela temporária própria.
Layout desktop PT 1363x936, OTC. Não envia dados ao Worker nem opera.
"""
import io, json, re, subprocess, sys, time
from PIL import Image, ImageOps
from playwright.sync_api import sync_playwright

def ocr(im, box, digits=False):
    crop = ImageOps.invert(im.crop(box).convert("L"))
    crop = ImageOps.autocontrast(crop.resize((crop.width*4,crop.height*4)))
    buf = io.BytesIO()
    crop.save(buf, "PNG")
    args = ["tesseract","stdin","stdout","--psm","7"]
    if digits:
        args += ["-c","tessedit_char_whitelist=0123456789:"]
    return subprocess.run(args,input=buf.getvalue(),capture_output=True,
                          timeout=4,check=True).stdout.decode().strip()

def read(page, target):
    im = Image.open(io.BytesIO(page.screenshot()))
    if im.size != (1363,936):
        return None
    label = ocr(im,(134,67,304,90))
    timer = ocr(im,(844,70,896,97),True)
    if not re.fullmatch(re.escape(target)+r"\s*\(OTC\)\s*[▼▾v]?",label,re.I):
        return None
    if not re.fullmatch(r"00:[0-5]\d",timer):
        return None
    return int(timer[-2:])

def sample(page,target,previous):
    now = time.monotonic()
    val = read(page,target)
    if val is None:
        return None, None
    result = None
    if previous:
        t,old = previous
        if 0 < old-val <= 5 and abs(now-t-(old-val)) < 1.25:
            result = dict(state="PREVIEW_ONLY",market=dict(asset=target+" (OTC)",
                          timer_sec=val,account_mode="UNKNOWN"))
    return (now,val),result

def test():
    from PIL import ImageDraw, ImageFont
    class Frame:
        def draw(self,name,timer):
            im=Image.new('RGB',(1363,936),'#192033')
            pen=ImageDraw.Draw(im)
            pen.text((139,71),name,'white',font=ImageFont.truetype('LiberationSans-Bold.ttf',12))
            pen.text((846,70),timer,'white',font=ImageFont.truetype('LiberationSans-Regular.ttf',20))
            buf=io.BytesIO()
            im.save(buf,'PNG')
            self.data=buf.getvalue()
        def screenshot(self):
            return self.data
    page=Frame()
    for name,timer,expected in [('Amazon (OTC)','00:15',15),('Amazon (OTC)','00:05',5),
                                ('Amazon (OTC)','12:24',None),('Ronin (OTC)','00:11',None),
                                ('','',None)]:
        page.draw(name,timer)
        value=read(page,'Amazon')
        assert value==expected,(name,timer,value)
    page.draw('Amazon (OTC)','00:15')
    for old,ok in [(17,True),(15,False),(10,False),(50,False)]:
        assert bool(sample(page,'Amazon',(time.monotonic()-2,old))[1])==ok
    print('9 testes sintéticos passaram')

def main():
    target=sys.argv[1]
    testing=target=='--test'
    if testing: return test()
    with sync_playwright() as pw:
        browser=pw.chromium.launch(headless=False,chromium_sandbox=True)
        page=browser.new_page(viewport=dict(width=1363,height=936),device_scale_factor=1)
        url='https://iqoption.com/traderoom'
        page.goto(url,wait_until='domcontentloaded')
        input('Abra a conta de prática e o ativo OTC. Enter inicia 60 s de prévia local. ')
        prev=None
        end=time.monotonic()+60
        while time.monotonic()<end and not page.is_closed():
            if page.url.split('?')[0].rstrip('/')!=url:
                break
            prev,data=sample(page,target,prev)
            print(json.dumps(data or {'state':'SEM_LEITURA_CONFIRMADA'}),flush=True)
            time.sleep(1)

if __name__=='__main__':
    main()
