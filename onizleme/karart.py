import os
from PIL import Image
R=os.environ['ANDROID_HOME']+'/emulator/resources/'
# yalniz ekran goruntusu icin: emulatorun sanal odasi karanlik (gece) yapilir
for f in ('Toren1BD_Main.png','Toren1BD_Decor.png','poster.png'):
    im=Image.open(R+f); print(f,im.size,im.mode); Image.new(im.mode,im.size,(6,8,14,255)[:len(im.getbands())]).save(R+f)
open(R+'Toren1BD.posters','w').close()
