import uiautomator2 as u2, subprocess, json, time, os, re, traceback
P='com.kutup.navigasyon'; O='onizleme/out'; os.makedirs(O,exist_ok=True)
sh=lambda *a: subprocess.run(['adb',*a],capture_output=True,text=True).stdout
log=open(O+'/log.txt','w')
def L(*a): print(*a,flush=True); print(*a,file=log,flush=True)
L('saat',sh('shell','date'))
def demo():
    sh('shell','settings','put','global','sysui_demo_allowed','1')
    for c in ('enter','clock -e hhmm 2130','network -e wifi hide -e mobile hide -e airplane show','battery -e level 100 -e plugged false','notifications -e visible false'):
        sh('shell','am broadcast -a com.android.systemui.demo -e command '+c)
demo(); sh('shell','settings','put','global','hide_error_dialogs','1')
apk=subprocess.run("find . -name '*debug*.apk'|head -1",shell=True,capture_output=True,text=True).stdout.strip()
L(sh('install','-r','-g',apk)); sh('shell','pm','grant',P,'android.permission.CAMERA')
d=u2.connect(); d.implicitly_wait(6)
def klavye():
    time.sleep(1)
    if 'mInputShown=true' in sh('shell','dumpsys input_method'): d.press('back'); time.sleep(1.2)
for m in sh('shell','ime list -s').split(): L('ime',m,sh('shell','ime disable '+m).strip())
shot=lambda n:(time.sleep(1.5),d.screenshot(f'{O}/{n}.png'))
rid=lambda i:d(resourceId=f'{P}:id/{i}')
def prefs():
    sh('shell','am','force-stop',P); sh('push','onizleme/prefs.xml','/data/local/tmp/p.xml'); sh('shell','chmod','644','/data/local/tmp/p.xml')
    sh('shell',f'run-as {P} mkdir -p shared_prefs'); sh('shell',f"run-as {P} sh -c 'cat /data/local/tmp/p.xml > shared_prefs/kutup_prefs.xml'")
def start(): sh('shell','am','start','-W','-n',P+'/.MainActivity'); demo(); time.sleep(7)
def find(i,top=False):
    if top:
        for k in range(5):
            pn=rid('advancedPanel').info['bounds']; d.swipe(540,pn['top']+60,540,pn['bottom']-40,0.15); time.sleep(.5)
    for k in range(9):
        if rid(i).exists(timeout=1): 
            b=rid(i).info['bounds']; pn=rid('advancedPanel').info['bounds']
            if b['bottom']<=pn['bottom']-5 and b['top']>=pn['top']+5: return rid(i)
            up=b['bottom']>pn['bottom']-5
        else: up=True
        pn=rid('advancedPanel').info['bounds']; m=(pn['top']+pn['bottom'])//2; h=(pn['bottom']-pn['top'])//4
        d.swipe(540,m+h,540,m-h,0.4) if up else d.swipe(540,m-h,540,m+h,0.4); time.sleep(.6)
    return rid(i)
time.sleep(30); prefs(); start(); time.sleep(5); shot('ekran-gece')
rid('dayTab').click(); time.sleep(4); shot('gunduz'); L('GUNDUZ',rid('latitudeResult').get_text())
rid('showMapButton').click(); time.sleep(2); shot('gunduz-harita'); d(text='Dünya').click(); shot('gunduz-dunya'); d(text='Kapat').click()
import math
cam=sh('shell','dumpsys media.camera')
def num(k,n):
    m=re.search(re.escape(k)+r'[^\n]*\n\s*\[([^\]]*)\]',cam); L(k,m and m[1]); return [float(x) for x in m[1].split()[:n]]
fl=num('android.lens.info.availableFocalLengths',1)[0]; ph=num('android.sensor.info.physicalSize',2)
fov=2*math.degrees(math.atan(max(ph)/(2*fl))); L('kamera gorus acisi',fov)
L(subprocess.run(['python3','onizleme/gen.py',f'{fov:.3f}'],capture_output=True,text=True))
res=[]
for c in json.load(open('onizleme/cases.json')):
    try:
        sh('shell','rm -f /sdcard/Download/*.jpg'); prefs()
        f=c['id']+'.jpg'; sh('push','onizleme/'+f,'/sdcard/Download/'+f)
        sh('shell',f'touch /sdcard/Download/{f}; am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/{f}'); time.sleep(3)
        for q in ('com.google.android.documentsui','com.android.documentsui'): sh('shell','am','force-stop',q)
        d.press('home'); time.sleep(1)
        start(); rid('advancedToggleButton').click(); time.sleep(1)
        find('galleryButton').click(); time.sleep(4)
        d.screenshot(f'{O}/secici-{c["id"]}.png')
        y=d(text='Recent images').info['bounds']['bottom']; d.click(215,y+230); time.sleep(5)
        if not rid('controlPanel').exists: L('secici kapanmadi'); d.screenshot(f'{O}/secici2-{c["id"]}.png')
        find('dateModeManual').click()
        for i,v in (('manualDateInput',c['tarih']),('manualTimeInput',c['saat']),('manualPitchInput',str(c['egim'])),('manualRollInput','0')):
            find(i).set_text(v); time.sleep(.6); klavye()
        find('manualPitchInput'); L(c['id'],'alanlar',[rid(i).get_text() if rid(i).exists else None for i in ('manualDateInput','manualTimeInput','manualPitchInput','manualRollInput')])
        find('calculateButton',True).click()
        t0=time.time()
        while time.time()-t0<150:
            time.sleep(2); r=rid('latitudeResult').get_text()
            if 'KONUMUNUZ' in r or 'emedi' in r or 'hata' in r.lower(): break
        find('azimutuResult',True); info=rid('azimutuResult').get_text(); shot('gece-'+c['id']+'-ayrinti')
        rid('advancedToggleButton').click(); shot('gece-'+c['id'])
        rid('showMapButton').click(); time.sleep(2); shot('gece-'+c['id']+'-harita')
        if d(text='Kapat').exists(timeout=2): d(text='Kapat').click()
        res.append(dict(c,sonuc=r,ayrinti=info,sure=round(time.time()-t0))); L(json.dumps(res[-1],ensure_ascii=False))
    except Exception: L(c['id'],traceback.format_exc()); d.screenshot(f'{O}/hata-{c["id"]}.png')
json.dump(res,open(O+'/sonuclar.json','w'),ensure_ascii=False,indent=1)
prefs(); start(); rid('advancedToggleButton').click(); shot('ayarlar')
try: find('flipCalButton').click(); shot('masa-kalibrasyon')
except Exception: L(traceback.format_exc())
L(sh('shell','logcat -d | grep -A12 FATAL'))
