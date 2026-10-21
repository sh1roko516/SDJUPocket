from PIL import Image
import json, os
items=json.load(open("samples/captchas/index.json"))
SC=4
cols, rows = 3, 10
W,H = 100*SC+10, 25*SC+12
canvas = Image.new("RGB", (cols*W, rows*H), (200,200,200))
for idx,it in enumerate(items):
    im = Image.open(it["file"]).convert("RGB").resize((100*SC, 25*SC), Image.NEAREST)
    cx = (idx % cols)*W + 5
    cy = (idx // cols)*H + 6
    canvas.paste(im, (cx, cy))
canvas.save("samples/captchas/montage.png")
print(canvas.size)
