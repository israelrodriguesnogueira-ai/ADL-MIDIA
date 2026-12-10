import json,re,unicodedata
from collections import Counter
from pathlib import Path
from PIL import Image,ImageOps
import pytesseract

def normalize(s):
    return ''.join(c for c in unicodedata.normalize('NFKD',s.upper()) if not unicodedata.combining(c)).strip()

def consensus(values):
    counts=Counter(v for v in values if v is not None)
    if not counts:return None
    v,n=counts.most_common(1)[0]
    return v if n>=3 and n>len(values)/2 else None

def asset(s):
    m=re.fullmatch(r'([A-Z]{3})\s*/\s*([A-Z]{3})(?:\s*\(?\s*(OTC)\s*\)?)?',normalize(s))
    return m[1]+'/'+m[2]+(' OTC' if m[3] else '') if m else None

def timer(s):
    m=re.fullmatch(r'(\d{1,2}):([0-5]\d)',s.strip())
    return int(m[1])*60+int(m[2]) if m else None

def read(image,rois_path=None):
    cfg=json.loads(Path(rois_path or Path.home()/'aion-rois.json').read_text())
    w,h=image.size
    rw,rh=cfg['reference_size']
    if abs(w/h-rw/rh)>0.01:raise ValueError('ROI_LAYOUT_MISMATCH')
    raw={}
    for name in ('asset','account_mode','timer','stake'):
        x,y,X,Y=cfg[name]
        box=tuple(round(v*s) for v,s in zip((x,y,X,Y),(w/rw,h/rh,w/rw,h/rh)))
        if not (0<=box[0]<box[2]<=w and 0<=box[1]<box[3]<=h):raise ValueError('INVALID_ROI')
        crop=ImageOps.autocontrast(image.crop(box).convert('L'))
        crop=crop.resize((crop.width*3,crop.height*3))
        raw[name]=[pytesseract.image_to_string(crop,config=f'--psm {p}',timeout=3).strip() for p in (6,7,11,13)]
    modes=[normalize(s) for s in raw['account_mode']]
    demo=not any(re.search(r'\b(REAL|LIVE)\b',s) for s in modes) and sum(s in ('DEMO','DEMONSTRACAO','CONTA DEMO','CONTA DE PRATICA') for s in modes)>=3
    return {'asset':consensus([asset(s) for s in raw['asset']]),'timer_seconds':consensus([timer(s) for s in raw['timer']]),'account_mode':'DEMO' if demo else 'UNKNOWN','is_demo':demo,'raw_texts':raw,'can_execute':False}
