# 🌌 Kutup Navigasyon Sistemi - Polaris Enlem Hesaplayıcı

Gece gökyüzü fotoğrafından **Polaris (Kutup Yıldızı)** tespit ederek bulunduğunuz **enlem**i hesaplar.

## 🎯 Sistem Nedir?

- **Polaris'i Otomatik Tespit**: Foto içinden akıllı algoritma ile Polaris bulur
- **Enlem Hesaplar**: Polaris'in yüksekliğinden enlem çıkarır
- **Offline Çalışır**: İnternet gerekmez, sadece fotoğraf ve algoritma yeterli
- **Hata Analizi**: Hesaplanan enlem için hata payını döndürür

## 📋 Kurulum

### 1. Python 3.8+ Gerekli

```bash
python --version
```

### 2. Sanal Ortam Oluştur

**Windows:**
```bash
python -m venv venv
venv\Scripts\activate
```

**Mac/Linux:**
```bash
python3 -m venv venv
source venv/bin/activate
```

### 3. Kütüphaneleri Yükle

```bash
pip install -r requirements.txt
```

## 🚀 Kullanım

### Basit Kullanım

```bash
python main.py sky.jpg
```

### Kamera FOV Belirtme

```bash
python main.py sky.jpg --fov 55
```

**Tipik FOV Değerleri:**
- Akıllı telefon geniş açı: 60-70°
- Standart telefon: 50-60°
- Teleskop: 1-2°

### Pusula Sensörü Entegrasyonu

```bash
# Telefon kuzeye bakıyor (default)
python main.py sky.jpg --fov 60 --azimuth 0

# Telefon doğuya bakıyor
python main.py sky.jpg --fov 60 --azimuth 90

# Telefon batıya bakıyor
python main.py sky.jpg --fov 60 --azimuth 270

# Pusula sensörünü devre dışı bırak
python main.py sky.jpg --fov 60 --no-compass
```

**Azimuth Sistemi:**
- `0°` = Kuzey ✓ (İDEAL)
- `90°` = Doğu
- `180°` = Güney
- `270°` = Batı

### Debug Modu (Detaylı Çıktı)

```bash
python main.py sky.jpg --fov 60 --debug
```

## 📸 Fotoğraf Çekme İpuçları

1. **Telefonu kuzeye çevirin** - Polaris, gökyüzünün kuzeyde en üst noktasına yakındır
2. **Tripod kullanın** - Kararlı tutmak gerekli
3. **Uzun pozlama yapın** - ISO yüksek, açıklık f/2.8 veya daha açık
4. **Ufuk görünmesin** - Merkeze yıldızları al
5. **Şehir ışıklarından uzak** - Daha temiz yıldızlar

## 📊 Çıktı Örneği

```
============================================================
🌌 KUTUP NAVIGASYON SİSTEMİ - POLARIS ENLEMİ HESAPLAYICI 🌌
============================================================

🧭 Pusula Sensörü: AÇIK
   Azimuth: 0°
   Yön: Kuzey

📊 SONUÇLAR
────────────────────────────────────────────────────────────
Tahmini Enlem:        40.25°
Hata Payı:            ±1.5°
Aralık:               38.75° → 41.75°
Polaris Yüksekliği:   40.25°

🔍 POLARIS KONUMU
────────────────────────────────────────────────────────────
X (Yatay):            512.3 piksel
Y (Dikey):            285.7 piksel
Parlaklık:            185.2

🧭 PUSULA BİLGİSİ
────────────────────────────────────────────────────────────
Azimuth:              0.0°
Yön:                  Kuzey
Kuzeye Sapma:         0.0°
Kuzeye Bakıyor mu:    Evet ✓

📸 GÖRÜNTÜ BİLGİSİ
────────────────────────────────────────────────────────────
Görüntü Boyutu:       1080x1920 piksel
Dikey FOV:            60°
Toplam Yıldız:        156 (tespit edilen)
```

## 🔧 Sistem Mimarisi

```
main.py
├── star_detection.py    → Görüntüde yıldız tespit
├── polaris_finder.py    → Polaris seçim algoritması
├── latitude_solver.py   → Enlem hesaplama
└── compass.py           → Pusula sensörü (azimuth/yön)
```

### star_detection.py
- OpenCV ile eşik değer uygulanır
- Parlak noktalar tespit edilir
- Her yıldız için merkez koordinatı ve parlaklık kaydedilir

### polaris_finder.py
- En parlak 30 yıldız incelenir
- 3 kriter skorlanır:
  - **Yukarıda Olma (0.4 ağırlık)**: Polaris üst kısımda
  - **Parlaklık (0.3 ağırlık)**: Yeterince parlak
  - **İzolasyon (0.3 ağırlık)**: Etrafında az yıldız

### latitude_solver.py
- Polaris piksel Y koordinatını dereceye çevirir
- **Formül**: Polaris yüksekliği (°) ≈ Enlem (°)
- Hata payını hesaplar

### compass.py
- Telefon pusula sensöründen azimuth alır
- Hangi yöne baktığını belirler (Kuzey, Doğu, vb.)
- Kuzeye bakıp bakmadığını kontrol eder
- **Mock mod**: Test için simülasyon
- **Sensör mod**: Gerçek Android/iOS sensörü (geliştirme aşamasında)

## ⚠️ Hassasiyet ve Hata

| Durum | Hata Payı |
|-------|-----------|
| Tripodsuz, el titreşimi | ±3-5° |
| Tripod, sabit tutma | ±1-2° |
| Profesyonel kurulum | ±0.5-1° |

## 🌍 Kullanım Alanları

- ✅ Kutup Yarışması
- ✅ Astronomik navigasyon eğitimi
- ✅ Acil durum konumlandırması (GPS yokken)
- ✅ Gökbilim öğrenci projeleri

## 📱 Mobil Versiyona Taşıma

Bu Python prototipi şu platformlara taşınabilir:
- **Android**: Kotlin + OpenCV SDK
- **iOS**: Swift + Vision Framework
- **Web**: Python Flask + OpenCV

## 🧮 Matematiksel Temeller

**Polaris Yüksekliği = Bulunduğunuz Enlem**

Gözlemci homojen Dünya'nın üzerindeyse:
```
h = Polaris'in açısal yüksekliği (derece)
φ = Bulunduğunuz enlem (derece)

h ≈ φ (Kutup Yıldızı basit yaklaşımı için)
```

Daha doğru:
```
h = 89.26° - RA(Polaris) + Local Sidereal Time
```

Şu anda basit yaklaşım kullanıyoruz.

## 🚧 Gelecek Geliştirmeler

- [ ] Cassiopeia fotoğraflarıyla da çalışmasını sağla
- [ ] Tam plate solving algoritması (tüm gökyüzü)
- [ ] Çoklu yıldız üçgenlerine dayalı konum bulma
- [ ] Telefon pusulayla doğu-batı sensörleme
- [ ] Boylam hesaplama (hassas saat gerekir)

## 💡 İpuçları

- FOV değerini telefon spesifikasyonundan öğrenin
- Test için bilinen enlemden fotoğraf çekin
- Parlaklık threshold'u (180) kararsızsa değiştirin
- Debug modu ile algoritmanın çalışmasını gözlemleyin

## 📝 Lisans

Eğitim ve araştırma amaçlı kullanılabilir.

## 🤝 Destek

Sorun yaşarsanız:
1. Debug modu çalıştırın: `python main.py sky.jpg --debug`
2. Fotoğraf kalitesini kontrol edin
3. FOV değerini doğrulayın

---

**Yapıldı**: Kutup Yarışması
**Hedef**: GPS olmadan yıldızlarla konum bulma

## APK Download
- See APK_DOWNLOAD.md for direct release link format.

## Method and Sources (Jury)
- See `METHOD_AND_SOURCES_TR.md` for explainable methodology and references.


## Dunya capinda konum (zenit yontemi, tamamen cihaz ici)

HESAPLA'ya basinca uygulama once zenit yontemini dener (internet gerekmez):

1. Yildizlar tespit edilir; `StarPlateSolver` bunlari `assets/star_catalog_j2000.bin` (Hipparcos, <=5.5 kadir) ile eslestirir
   ve kameranin gokyuzundeki yonelimini (kamera->ICRS matrisi) bulur.
2. `TiltSensor/TiltEstimator` ivmeolcer+jiroskoptan zenit yonunu (yercekimi) kamera ekseninde verir.
3. `ZenithFix` zenit yonunu ve saati (UTC, saniye hassasiyeti) kullanarak enlem+boylami hesaplar.
   Olmazsa (yildiz yok/eslesmedi/egim verisi yok) eski kutup yildizi yontemine dusulur.

Hata butcesi: 1° egim hatasi ~111 km; saat 1 sn ~0.35 km; plaka cozumu ~0.5 km. Bu yuzden telefonu sabit tutun (aci rehberi).
Katalog uretimi: `python3 tools/build_star_catalog.py <stars.6.json> 5.5` (kaynak lisansi: NOTICE_STAR_CATALOG.txt).
Lens distorsiyonu modellenmez; FOV kamera metadatasindan alinir (+-%7 tolere edilir).

### Hatayi dusuren adimlar
- Sensor kalibrasyonu (KALIBRE ET): bilinen konumda cekilen karelerden telefonun sabit egim sapmasi ogrenilir (en az 8-10 kare).
- Seri cekim: 5 kare ayri cozulur, titreme agirlikli ortalama alinir (aykiri kareler atilir); hata ~1/sqrt(N) azalir.
- Atmosfer kirilmasi: yildizlarin gorunur konumlari zenite dogru kayar; plaka cozumunde duzeltilir.
- Otomatik cekim: halka dolunca (aci dogru ve titreme <0.1°) kendisi ceker.
- Dondurme (swing) kendi kendine kalibrasyon: seri cekimde (12 kare) her karede telefon AYNI egimle ~90° dondurulur;
  sabit sensor sapmasi her karede dunya cercevesinde farkli yone doner, `SwingSolver` bunu konum dagilimindan kestirip giderir.
  Bilinen konum gerekmez. Simulasyon: bilinmeyen 0.6° sapmada medyan ~4 km (el titremesi 0.1°), ~1.6 km (cok sabit).

### Yildiz cozumu iyilestirmeleri
- Yildiz merkezi 5x5 pencerede arka plan cikarilmis agirlikli ortalamayla piksel altina tasinir.
- Tek katsayili radyal lens distorsiyonu (k1) cozumden sonra taranip kestirilir; belirgin iyilesme yoksa kullanilmaz.
  Sentetik testte k1=-0,04 icin kestirim -0,040±0,001, aci hatasi 0,01-0,45° -> 0,001-0,003°.
- Seri cekim 12 kare; cozum arka planda; titreyen kareler sayilmaz.
- Otomatik tarih/saat kapaliysa uyari verilir (1 sn ~ 0,35 km).

## Gunduz modu: Gunes kalibrasyonu ve ortalama
- Her Gunes olcumu 5 hizli kareden ortalanir (merkez ve egim gurultusu azalir).
- "GUNESLE KALIBRE ET" (Gelismis ayarlar): konumu bildiginiz yerde >=4 Gunes olcumunden sabit egim sapmasi cozulur,
  TiltCalibration'a eklenir ve gunduz + gece olcumlerinde kullanilir. Simulasyonda 0.25 derece sapmada kullanim hatasi
  medyan ~18 km -> ~3 km; gercek telefonda dogrulanmadi.
- Uygulama, mevcut olcumlere gore en iyi sonraki olcum saatini onerir.

## Ufuk modu (sekstant mantigi)
Gelismis ayarlarda "UFUK KULLAN": gunduz Gunes olcumunde karedeki deniz/duz arazi ufku bulunur, ufuk duzleminden
dikey yon ivmeolcersiz hesaplanir (ufuk cokusu goz yuksekligiyle duzeltilir). Ufuk karede net, duz olmali; dag/engebe ya da
sensorle >3 derece uyusmazlik varsa otomatik atlanir ve sensore donulur. Simulasyon: ~0.02 derece (~2-3 km) zenit hatasi
(%0.2 odak hatasiyla); gercek ufuk (sis, dalga, kavis) ve lens bozulmasi dogrulanmadi.

## Kamera merkezi ve birlesik sonuc
- Plaka cozucu artik piksel indeksi merkez kabulunu kullaniyor ((w-1)/2; yildiz dedektoruyle ayni). Onceki w/2 kabulu
  kalibrasyonsuz cekimde ~0.7 piksellik sabit kayma (~1-1.5 km) demekti.
- Kamera LENS_INTRINSIC_CALIBRATION bildirirse optik merkez kaymasi yildiz ve Gunes olcumlerinde duzeltilir, gorus acisi fx'ten
  alinir. Simulasyon: 25x18 px kaymada duzeltmesiz medyan 53 km, duzeltmeli 1.6 km. Cerceve tanimi degistigi icin eski sensor
  kalibrasyonu bir kez sifirlanir. Gercek telefonlarda bildirilen degerler dogrulanmadi.
- Ayni yerden alinan gece/gunduz sonuclari hata agirlikli birlestirilir ("BIRLESIK" satiri); tutarsiz sonuc disarida kalir.
- Yildiz kirilmasi da barometre basinciyla olceklenir; Gunes konumu Yer Zamani (TT) ile hesaplanir.

## Hassasiyet (kod tarafi)
- Gunes konumu: NREL SPA (+/-0.0003 derece), pvlib referansiyla 0.003 yay-saniyesi icinde ayni. Eski Meeus formulu 31"ye (~1 km) kadar hataliydi.
- Zaman olcekleri: yildiz zamani UT1 (DUT1 = +0.07 s), yorunge/presesyon TT (UTC + 69.184 s).
- Kirilma: Bennett + Meeus duzeltmesi (gorunen yukseklik), barometre basinci ve istege bagli hava sicakligi.
- Ufuk: tam koni modeli (cokus azimut boyunca dogru); 30 m goz yuksekliginde duzlem yaklasimina gore hata 0.016 -> 0.005 derece.

## Alacakaranlik modu (gemicilerin en hassas olcumu)
UFUK KULLAN acikken gece modunda: gun batimindan ~20-40 dk sonra ufuk ve parlak yildizlar ayni karede (telefon 6-~23 derece
egimde). Yildizlar kamera yonunu, ufuk gercek dikeyi verir; ivmeolcer kullanilmaz, ikisi ayni pozlamada oldugu icin titreme
etkisizdir. Ufka yakin yildizlarin kirilmasi plaka cozumunde odak uzakligiyla birlikte modellenir (refineWithRefraction).
Simulasyon (kadir <=3, aberasyon+kirilma uygulanmis, elde): 40/48 cozuldu, medyan 1.3 km, p90 2.4 km; ayni karede el sensoru
ile 11 km. Gercek alacakaranlik goruntusunde (yildiz sayisi, ufuk kontrasti) dogrulanmadi.

## Diger uygulamalardan uyarlananlar
- GPS ILE DOGRULA (GPS Anti Spoof fikri): istege bagli, varsayilan kapali. Acikken her sonucun GPS'e gore GERCEK hatasi
  gosterilir ve sonuc gunlugune yazilir; kalibrasyon diyaloglari GPS konumuyla dolar. Konum hesabi GPS kullanmaz.
- SONUC GUNLUGU (CSV): zaman, yontem, konum, tahmini hata, GPS, gercek hata, kalibrasyon, basinc, rota/hiz, ufuk.
- Hareket duzeltmesi (running fix) SunSolver.applyMotion olarak kodda duruyor; arayuzden kaldirildi (sabit gozlemci).

## Dunya haritasi ve gezegenler
- HARITA tusu (ana ekran): cevrimdisi dunya haritasi (Natural Earth 1:50m kara, kamu mali; assets/world_land_50m.bin),
  tahmini konum + %68 hata cemberi, birlesik sonuc, GPS (dogrulama aciksa) ve her Gunes olcumunun konum cemberi
  (merkez: Gunes'in tam altindaki nokta, yaricap: zenit uzakligi). Iki parmakla yakinlastirma/kaydirma.
- Gezegenler (Merkur, Venus, Mars, Jupiter, Saturn): Astronomy Engine (MIT, Don Cross) ile cekim anindaki konumlari plaka
  cozumunde eslestirmeye eklenir. Simulasyon: kadir <=2.3 seyrek alacakaranlik karelerinde cozum 13/23 -> 19/23.

## Cozucu guvenilirligi (yanlis cozum korumasi)
- Kabul kurali sikilasti: parlak gozlemlerin en az %25'i eslesmeli (eskiden sadece >= 8). Gorus acisi yanlis tahmin
  edildiginde cozucu 8/40 eslesmeli YANLIS bir gokyuzu bolgesi kabul edebiliyordu (12.000 km hata).
- Galeri fotograflari icin genis gorus acisi taramasi (20-120 derece), daha siki kabulle (%40 eslesme, rms < 0.04 derece).
- Normal gece yolunda da kirilma + odak birlikte uydurulur (alt yildizlarin fazla kirilmasi gorus alanini ~%0.04 basiyordu).
- Ornek uctan uca test (sentetik Urgup fotografi, uygulamanin dedektoru): dogru egimle 0.5 km.

## Yapay ufuk modu (gunduz, her yerde, ivmeolcersiz)
Karadaki gezginlerin su/yag kabi yontemi: sivi yuzeyi tam yatay; ayni karede Gunes ve sudaki yansimasi gorulurse
yukari = birim(v_gunes - v_yansima), gorunen yukseklik = aradaki aci / 2. Ivmeolcer, kamera-sensor hizasi ve el
titremesi devre disi. Yansima, sensorun ongordugu yerin 6 derece cevresinde aranir (lens parlamasi Gunes'in merkeze
gore simetriginde olusur). Kamera olcegi (odak) hatasi tek sistematik: coklu olcumde konumla birlikte kestirilir
(SunSolver.solveWithScale). Simulasyon (10 konum, 3 sabah + 3 aksam, Gunes 8-30 derece): medyan ~3 km
(olcek kestirimi olmadan 5.3 km). Yildiz cozumleri FOV ve k1'i saklar (yapay ufukta kullanilir).
Gercek su yuzeyi, ruzgar, yansima parlakligi ve lens parlamasi gercek telefonda dogrulanmadi.

## Kapsiz gunduz icin konum gerektirmeyen kalibrasyonlar
- Gece seri cekim (12 kare, farkli yonler) SwingSolver ile buldugu sensor sapmasini artik kalici kalibrasyona yazar;
  gunduz Gunes olcumleri de duzelir. Not: gece egimine gore sapmanin bir bileseni gozlenemez (yukari yon); gunduzle gece
  egimi yakin oldukca aktarim daha tam olur.
- MASA KALIBRASYONU (FlipCalibration): her ivmeolcer ekseni +g ve -g yonunde ayni destekte olculur; b = (arti + eksi)/2,
  destek egimi birbirini goturur. Test: 2 derece egik masada 0.50 derecelik Gunes zenit hatasi -> 0.005 derece.
  Kamera-sensor hizasizligini olcmez (gok kalibrasyonu/gece seri cekim onu giderir); gok kalibrasyonu olan donuslere yazilmaz.
