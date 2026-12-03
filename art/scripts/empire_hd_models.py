#!/usr/bin/env python3
"""Generate the Empire's sculpted block models and their 32px material textures."""
import json, random
from pathlib import Path
from PIL import Image, ImageDraw
ROOT = Path(__file__).resolve().parents[2] / 'src/main/resources/assets/guildmark'
NAMES = 'charter_desk war_table power_axle ward_pylon ley_tap foundry_core sky_dock golem_assembler abyss_lift aether_reactor rift_gate wonder_plinth'.split()
COLORS = {'wood':(107,58,27),'gold':(203,148,42),'stone':(92,94,105),'iron':(91,108,119),'dark':(37,34,52),'paper':(211,186,128),'cyan':(43,206,214),'violet':(142,72,202),'fire':(240,98,22),'white':(203,208,204),'red':(170,38,35)}
# Each block owns its palette; filenames cannot collide with pre-existing textures.
for name in NAMES:
    elements=[]; used=set()
    def box(a,b,mat,rot=None):
        used.add(mat)
        e={'from':a,'to':b,'faces':{f:{'uv':[0,0,16,16],'texture':'#'+mat} for f in ('down','up','north','south','west','east')}}
        if rot: e['rotation']={'origin':rot[0], 'axis':rot[1], 'angle':rot[2]}
        elements.append(e)
    def corners(y0,y1,mat='gold',size=2,lo=1,hi=13):
        for x in (lo,hi):
            for z in (lo,hi): box([x,y0,z],[x+size,y1,z+size],mat)
    def tiers(mats):
        for a,b,m in mats: box(a,b,m)
    if name in ('charter_desk','war_table'):
        corners(0,9,'wood',2,1,13)
        box([1,8,1],[15,11,15],'wood'); box([0,11,0],[16,12,16],'wood')
        for x in (0,14):
            for z in (0,14): box([x,12,z],[x+2,12.5,z+2],'gold')
        if name=='charter_desk':
            box([3,12,4],[12,13,12],'wood'); box([4,13,5],[11,14,11],'paper',([7.5,13,8],'x',-22.5))
            box([12,12,3],[14,14,5],'dark'); box([2,12,2],[4,13,4],'gold')
        else:
            box([2,12,2],[14,12.5,14],'paper')
            for x,z in ((4,4),(10,9)):
                box([x,12.5,z],[x+2,14,z+2],'stone'); box([x+.5,14,z+.5],[x+1.5,15,z+1.5],'stone')
            for x,z in ((7,5),(11,4),(5,10)): box([x,12.5,z],[x+.5,14,z+.5],'red')
    elif name=='power_axle':
        box([1,0,3],[15,2,13],'iron'); box([2,2,5],[14,5,11],'wood'); box([0,5,6],[16,10,10],'wood')
        for x in (2,11): box([x,4,5],[x+3,11,11],'iron'); box([x+.5,3,4],[x+2.5,12,12],'gold')
    elif name=='ward_pylon':
        tiers([([1,0,1],[15,2,15],'stone'),([3,2,3],[13,4,13],'gold'),([4,4,4],[12,12,12],'stone'),([5,12,5],[11,15,11],'fire'),([4,15,4],[12,16,12],'gold')]); corners(4,14,'gold',1,3,12)
    elif name=='ley_tap':
        box([3,0,3],[13,2,13],'dark'); corners(0,3,'gold',2,1,13); box([6,2,6],[10,15,10],'violet')
        for y in (3,7,11): box([5,y,5],[11,y+1,11],'gold')
        for x,z in ((2,7),(12,7),(7,2),(7,12)): box([x,2,z],[x+2,9,z+2],'gold')
    elif name=='foundry_core':
        box([1,0,2],[15,14,15],'iron'); box([3,3,1],[13,11,2],'fire')
        for x in (4,7,10): box([x,3,0],[x+1,11,1],'dark')
        for x in (0,14): box([x,1,3],[x+2,13,14],'stone')
        box([5,14,5],[11,16,11],'iron'); box([5,10,0],[11,12,1],'gold'); box([7,10,0],[9,12,.5],'cyan')
    elif name=='sky_dock':
        box([0,0,0],[16,4,16],'iron'); box([1,4,1],[15,6,15],'gold'); box([3,5,3],[13,6,13],'iron'); corners(6,9,'gold'); box([6,6,6],[10,7,10],'cyan')
        for x in (3,12): box([x,6,7],[x+1,15,8],'iron'); box([x,15,7],[x+1,16,8],'cyan')
    elif name=='golem_assembler':
        tiers([([1,0,1],[15,2,15],'iron'),([2,2,2],[14,4,14],'gold'),([4,4,4],[12,6,12],'iron')]);
        for x in (2,12): box([x,4,6],[x+2,15,10],'iron')
        box([2,14,6],[14,16,10],'gold'); box([6,9,6],[10,13,10],'cyan'); box([7,13,7],[9,14,9],'gold')
    elif name=='abyss_lift':
        box([0,0,0],[16,2,16],'dark'); box([2,2,2],[14,3,14],'violet')
        for x in (1,5,9,13): box([x,3,1],[x+1,4,15],'iron')
        for x in (2,12):
            box([x,3,3],[x+2,14,5],'iron',([x+1,3,4],'x',-22.5)); box([x,3,11],[x+2,14,13],'iron',([x+1,3,12],'x',22.5))
        box([2,13,6],[14,15,10],'gold'); box([7,4,7],[9,13,9],'iron')
    elif name=='aether_reactor':
        box([1,0,1],[15,3,15],'dark'); box([1,13,1],[15,16,15],'dark'); corners(2,14,'gold',2,2,12); box([5,3,5],[11,13,11],'cyan')
        for y in (5,10):
            box([4,y,4],[12,y+1,5],'gold'); box([4,y,11],[12,y+1,12],'gold'); box([4,y,5],[5,y+1,11],'gold'); box([11,y,5],[12,y+1,11],'gold')
    elif name=='rift_gate':
        box([0,0,0],[16,2,16],'dark'); box([3,2,7],[13,14,9],'violet')
        for x in (1,12): box([x,2,5],[x+3,14,11],'dark'); box([x+1,3,4],[x+2,13,5],'gold')
        box([1,13,5],[15,16,11],'dark'); box([6,14,4],[10,16,5],'cyan')
    else:
        tiers([([0,0,0],[16,2,16],'white'),([1,2,1],[15,4,15],'gold'),([2,4,2],[14,7,14],'white'),([3,7,3],[13,9,13],'gold'),([4,9,4],[12,10,12],'white'),([6,10,6],[10,14,10],'cyan')]); corners(9,14,'gold',1,3,12)
    tex={m:f'guildmark:block/{name}_hd_{m}' for m in sorted(used)}; tex['particle']=tex[next(iter(sorted(used)))]
    (ROOT/'models/block'/f'{name}.json').write_text(json.dumps({'parent':'minecraft:block/block','textures':tex,'elements':elements},indent=2)+'\n')
    for mat in used:
        rng=random.Random(name+mat); base=COLORS[mat]; im=Image.new('RGBA',(32,32)); p=im.load()
        for y in range(32):
            for x in range(32):
                delta=rng.randint(-18,18)+(12 if (x+y)%11==0 else 0); p[x,y]=tuple(max(0,min(255,c+delta)) for c in base)+(255,)
        d=ImageDraw.Draw(im); dark=tuple(int(c*.55) for c in base)+(255,); light=tuple(min(255,int(c*1.25)+15) for c in base)+(255,)
        d.rectangle((0,0,31,31),outline=dark,width=2); d.line((2,2,29,2),fill=light); d.line((2,2,2,29),fill=light)
        if mat in ('gold','iron','stone','dark'): 
            for x,y in ((4,4),(27,4),(4,27),(27,27)): d.rectangle((x,y,x+1,y+1),fill=light)
        im.save(ROOT/'textures/block'/f'{name}_hd_{mat}.png')
    print(name,len(elements))
