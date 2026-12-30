"""The pictures of the setup guide (drawable/guide_*.xml): the bike's screen, with what each page is about on it.

Run: python3 scripts/guide_art.py   (needs fonttools)
"""
import pathlib
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
R=str(pathlib.Path(__file__).resolve().parent.parent/"app/src/main/res")+"/"
BLUE,WHITE,GREY,DARK,GREEN="#4DA3FF","#FFFFFF","#3A424D","#14181D","#4FD67C"
f=TTFont(R+"font/barlow_condensed_bold.ttf"); g=f.getGlyphSet(); c=f.getBestCmap(); u=f["head"].unitsPerEm
def word(s,x,y,size):
    k=size/u; out=[]
    for ch in s:
        p=SVGPathPen(g,ntos=lambda v:f"{v:.2f}".rstrip("0").rstrip(".")); g[c[ord(ch)]].draw(TransformPen(p,(k,0,0,-k,x,y))); out.append(p.getCommands()); x+=g[c[ord(ch)]].width*k
    return "".join(out),x
def fill(d,col): return ("f",d,col)
def line(d,col,w): return ("s",d,col,w)
rr=lambda x,y,w,h,r:f"M{x+r},{y}h{w-2*r}a{r},{r} 0 0,1 {r},{r}v{h-2*r}a{r},{r} 0 0,1 {-r},{r}h{-(w-2*r)}a{r},{r} 0 0,1 {-r},{-r}v{-(h-2*r)}a{r},{r} 0 0,1 {r},{-r}z"
# The bike's screen, as in the app's icon. What is on it is drawn around (80, 42). Cropped to the frame: see VIEW.
base=[fill(rr(30,10,100,64,9),DARK),line(rr(30,10,100,64,9),BLUE,6)]
VIEW=(27,7,106,70)   # x, y, width, height
_,w=word("87",0,0,46); d,_=word("87",80-w/2,53,46)
qr=[]
for x,y in((59,20),(83,20),(59,44)): qr+=[line(f"M{x+2.5},{y+2.5}h13v13h-13z",WHITE,4),fill(f"M{x+6.5},{y+6.5}h5v5h-5z",WHITE)]
qr+=[fill("".join(f"M{83+a*6},{44+b*6}h6v6h-6z" for a,b in((0,0),(2,0),(1,1),(0,2),(2,2))),WHITE)]
ART={"access":[line("M61,43L74,56L99,30",GREEN,8)],
"auto":[line("M50,63C61,63 61,45 73,45S88,35 99,35",GREY,9),line("M50,63C61,63 61,45 73,45S88,35 99,35",BLUE,4),fill("M100,19a10,10 0 0,1 10,10c0,7.5 -10,17 -10,17s-10,-9.5 -10,-17a10,10 0 0,1 10,-10z",WHITE),fill("M100,25.4a3.6,3.6 0 1,0 0.01,0z",DARK)],
"install":[line("M80,22V50",WHITE,7),line("M67,39L80,52L93,39",WHITE,7),line("M62,63H98",WHITE,5)],
"pair":qr,
"ready":[fill(d,WHITE),line("M54,65H106",GREY,5),line("M54,65H86",BLUE,5)],
"alert":[line("M80,23V44","#FFC93C",8),line("M80,58V58.1","#FFC93C",9)]}
def xml(p):
    if p[0]=="f": return f'    <path android:pathData="{p[1]}" android:fillColor="{p[2]}" />\n'
    return f'    <path android:pathData="{p[1]}" android:strokeColor="{p[2]}" android:strokeWidth="{p[3]}" android:strokeLineCap="round" android:strokeLineJoin="round" />\n'
ABOUT={"access":"allowed","auto":"Android Auto's map","install":"download","pair":"a QR code","ready":"its speed","alert":"a warning"}
for k,v in ART.items():
    open(R+f"drawable/guide_{k}.xml","w").write(f'<?xml version="1.0" encoding="utf-8"?>\n<!-- Setup guide: the bike\'s screen, with {ABOUT[k]} on it. -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{VIEW[2]}dp" android:height="{VIEW[3]}dp" android:viewportWidth="{VIEW[2]}" android:viewportHeight="{VIEW[3]}">\n    <group android:translateX="{-VIEW[0]}" android:translateY="{-VIEW[1]}">\n'+"".join(map(xml,base+v))+"    </group>\n</vector>\n")
