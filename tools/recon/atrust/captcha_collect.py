import json, base64, io, os, ssl, urllib.request
from PIL import Image
import numpy as np

BUNDLED_PY = r"C:\\Users\\wly42\\.dsh\\dsh-runtimes\\dsh-primary-runtime\\dependencies\\python\\python.exe"
CTX = ssl.create_default_context(); CTX.check_hostname=False; CTX.verify_mode=ssl.CERT_NONE
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

def get(url, headers=None):
    req=urllib.request.Request(url, headers=headers or {"User-Agent":UA,"X-Requested-With":"XMLHttpRequest"})
    with urllib.request.urlopen(req, timeout=20, context=CTX) as r:
        return r.read()

os.makedirs("samples/captchas", exist_ok=True)
items=[]
for i in range(30):
    raw=get("https://authserver.sdju.edu.cn/authserver/kaptcha?uid=")
    d=json.loads(raw)
    b64=d["content"].split(",",1)[1]
    fn=f"samples/captchas/c{i:02d}.png"
    open(fn,"wb").write(base64.b64decode(b64))
    items.append({"uid":d["uid"],"file":fn,"type":d.get("kaptchaType")})
json.dump(items, open("samples/captchas/index.json","w"), indent=1)
print("saved", len(items))

def seg(fn):
    im=Image.open(fn).convert("RGB")
    a=np.asarray(im).astype(int)
    ink=((a.max(axis=2)-a.min(axis=2))>40) | (a.mean(axis=2)<160)
    cols=ink.any(axis=0)
    groups=[]; start=None
    for x,v in enumerate(cols):
        if v and start is None: start=x
        if not v and start is not None:
            groups.append((start,x-1)); start=None
    if start is not None: groups.append((start,len(cols)-1))
    return im, ink, groups

from collections import Counter
cnt=Counter(); rows=[]
for it in items:
    im,ink,g=seg(it["file"])
    cnt[len(g)]+=1
for it in items:
    im,ink,g=seg(it["file"])
    print(it["file"], "glyphs:", len(g), [(b-a+1) for a,b in g])
