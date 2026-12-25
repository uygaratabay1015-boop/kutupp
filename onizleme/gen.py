import numpy as np, cv2, struct, json, datetime as dt
from astropy.utils import iers; iers.conf.auto_download=False; iers.conf.iers_degraded_accuracy='ignore'
from astropy.time import Time; from astropy.coordinates import SkyCoord,EarthLocation,AltAz,get_sun; import astropy.units as u
b=np.frombuffer(open('src/main/assets/star_catalog_j2000.bin','rb').read()[4:],'>f4').reshape(-1,3).astype(float)
cat=SkyCoord(b[:,0]*u.deg,b[:,1]*u.deg,frame='icrs'); mag=b[:,2]
import sys; W,H,FOV=2400,1800,float(sys.argv[1]); f=(W/2)/np.tan(np.radians(FOV/2))
S=[('urgup','Ürgüp',38.6310,34.9120,'2026-12-15','21:30',55,160),
   ('istanbul','İstanbul',41.0082,28.9784,'2026-12-20','22:00',50,120),
   ('erzurum','Erzurum',39.9055,41.2658,'2026-12-18','19:30',60,300),
   ('londra','Londra',51.5074,-0.1278,'2026-12-12','23:45',45,200),
   ('sidney','Sidney',-33.8688,151.2093,'2026-12-14','15:30',55,150),
   ('quito','Quito',-0.1807,-78.4678,'2026-12-16','06:00',65,30)]
rng=np.random.default_rng(20261225); out=[]
for id,ad,lat,lon,d,t,p,az in S:
    T=Time(dt.datetime.fromisoformat(d+'T'+t)-dt.timedelta(hours=3)); loc=EarthLocation(lat=lat*u.deg,lon=lon*u.deg)
    fr=AltAz(obstime=T,location=loc,pressure=1013.25*u.hPa,temperature=10*u.deg_C,relative_humidity=0,obswl=.55*u.um)
    sun=get_sun(T).transform_to(AltAz(obstime=T,location=loc)).alt.deg
    aa=cat.transform_to(fr); al,A=aa.alt.rad,aa.az.rad
    v=np.stack([np.cos(al)*np.sin(A),np.cos(al)*np.cos(A),np.sin(al)],1)  # dogu,kuzey,yukari
    P,Z=np.radians(p),np.radians(az)
    fw=np.array([np.cos(P)*np.sin(Z),np.cos(P)*np.cos(Z),np.sin(P)]); rt=np.array([np.cos(Z),-np.sin(Z),0]); dn=-np.cross(rt,fw)
    z=v@fw; x=(W-1)/2+f*(v@rt)/z; y=(H-1)/2+f*(v@dn)/z
    ok=(z>.1)&(al>0)&(x>5)&(x<W-6)&(y>5)&(y<H-6)
    im=np.full((H,W),14.,np.float32); im+=np.linspace(0,6,H)[:,None]
    for X,Y,m in zip(x[ok],y[ok],mag[ok]):
        i,j=int(round(X)),int(round(Y)); s=1.15; fl=2600*10**(-.4*(m-2.))
        gy,gx=np.mgrid[j-5:j+6,i-5:i+6]; im[j-5:j+6,i-5:i+6]+=fl/(2*np.pi*s*s)*np.exp(-((gx-X)**2+(gy-Y)**2)/(2*s*s))
    im+=rng.normal(0,2.2,im.shape); g=np.clip(im,0,255).astype(np.uint8)
    cv2.imwrite(f'onizleme/{id}.jpg',cv2.merge([g,g,g]),[cv2.IMWRITE_JPEG_QUALITY,95])
    print(ad,'gunes',round(sun,1),'yildiz',int(ok.sum()),'<4.5:',int((ok&(mag<4.5)).sum()))
    out.append(dict(id=id,ad=ad,lat=lat,lon=lon,tarih=d,saat=t,egim=p))
json.dump(out,open('onizleme/cases.json','w'),ensure_ascii=False,indent=1)
