package com.kutup.navigasyon

import java.util.Locale

/**
 * YALNIZCA GOSTERIM: hesap modullerinin ASCII yazilmis mesajlarini ekrana Turkce harflerle cikarir ("Gunes" -> "Güneş").
 * Moduller bu metinlerin bir kismini karar vermek icin de kullandigindan (or. kalibrasyon notu) asillari degistirilmez.
 * Sozlukte olmayan kelimeler, sayilar ve birimler oldugu gibi kalir.
 */
object TurkishText {
    private val tr = Locale("tr", "TR")
    private val word = Regex("[A-Za-zÇĞİÖŞÜçğıöşü]+")

    fun display(s: String): String = word.replace(s) { m ->
        val w = m.value
        val t = words[w.lowercase(Locale.ROOT)]
        when {
            t == null -> w
            w.length > 1 && w.all { it.isUpperCase() } -> t.uppercase(tr)
            w[0].isUpperCase() -> t.substring(0, 1).uppercase(tr) + t.substring(1)
            else -> t
        }
    }

    private val words: Map<String, String> = """
        dokunmayin=dokunmayın tekrarlayin=tekrarlayın diger=diğer digeri=diğeri nasil=nasıl ekranin=ekranın kameranin=kameranın yapin=yapın
        gorunmuyor=görünmüyor sonuk=sönük baktigindan=baktığından cekirdegi=çekirdeği asiri=aşırı ortalayip=ortalayıp
        aci=açı acik=açık acilar=açılar acin=açın acisi=açısı aciyla=açıyla adimi=adımı adimlari=adımları ag=ağ
        aksam=akşam alanina=alanına alcak=alçak alin=alın alindigi=alındığı alinmis=alınmış alt=alt altina=altına
        altinda=altında altindadir=altındadır altta=altta anladim=anladım aralarinda=aralarında aralikta=aralıkta
        arasi=arası artik=artık artirir=artırır asagi=aşağı atildi=atıldı atlandi=atlandı ayarla=ayarla ayi=ayı
        ayiramiyor=ayıramıyor ayni=aynı bakar=bakar bakin=bakın bakiyor=bakıyor bakmiyor=bakmıyor
        basarisiz=başarısız basin=basın basinc=basınç basla=başla basladi=başladı baslatilamadi=başlatılamadı
        bati=batı batikuzey=kuzeybatı batimindan=batımından belirlenemedi=belirlenemedi belirsizligi=belirsizliği
        bildiginiz=bildiğiniz bilinen=bilinen bir=bir biraz=biraz birlesik=birleşik birlikte=birlikte bitir=bitir
        bolgesi=bölgesi boylami=boylamı bulunamadi=bulunamadı buyuk=büyük buyur=büyür buyutur=büyütür cek=çek
        ceker=çeker cekildi=çekildi cekildigi=çekildiği cekilecek=çekilecek cekilemedi=çekilemedi cekilir=çekilir
        cekiliyor=çekiliyor cekim=çekim cekimi=çekimi cekin=çekin cemberi=çemberi cemberleri=çemberleri
        cesitli=çeşitli cevirerek=çevirerek cevirin=çevirin cevirip=çevirip cihaz=cihaz cizgi=çizgi
        cizgisi=çizgisi cizgiyi=çizgiyi cok=çok cozulemedi=çözülemedi cozumu=çözümü dag=dağ dayanikli=dayanıklı
        dayayin=dayayın degerlerini=değerlerini degil=değil degildi=değildi degisen=değişen degismeli=değişmeli
        degistirilemez=değiştirilemez degistirmek=değiştirmek deniz=deniz dik=dik dikkat=dikkat dogru=doğru
        dogrulama=doğrulama dogrultun=doğrultun dogrultup=doğrultup dogruluk=doğruluk dogruysa=doğruysa dogu=doğu
        doguguney=güneydoğu dondurerek=döndürerek dondurun=döndürün dondurup=döndürüp donemi=dönemi donuk=dönük
        donusleri=dönüşleri donusu=dönüşü durusu=duruşu dusuk=düşük duz=düz duzeltmesi=düzeltmesi egim=eğim
        egimle=eğimle ekin=ekin eslestirilemedi=eşleştirilemedi
        esleşen=eşleşen farkli=farklı fotograf=fotoğraf fotografi=fotoğrafı fotografin=fotoğrafın fotosu=fotoğrafı
        fuzyonlu=füzyonlu galeri=galeri gecersiz=geçersiz gecildi=geçildi gelismis=gelişmiş gercek=gerçek
        giderildi=giderildi giderilemedi=giderilemedi gok=gök gokle=gökle gokyuzune=gökyüzüne gore=göre
        gorsel=görsel gorunebilir=görünebilir gorunmeli=görünmeli gorunsun=görünsün goruntu=görüntü
        gorunur=görünür gorus=görüş goster=göster goz=göz gun=gün gunduz=gündüz gunes=güneş gunese=güneşe
        gunesi=güneşi gunesin=güneşin gunesle=güneşle guney=güney guneybati=güneybatı guneyi=güneyi
        gunlugu=günlüğü guven=güven guveni=güveni guvensiz=güvensiz haci=haçı hassas=hassas hatali=hatalı
        hatasi=hatası hatayi=hatayı hazir=hazır hazirlanamadi=hazırlanamadı hazirlaniyor=hazırlanıyor
        hesaplanamadi=hesaplanamadı hesaplaniyor=hesaplanıyor hicbir=hiçbir hizasizligini=hizasızlığını icin=için
        iki=iki ikinci=ikinci ile=ile ince=ince indirin=indirin iptal=iptal ipucu=ipucu isigi=ışığı isik=ışık
        isinirken=ısınırken isleme=işleme islenemedi=işlenemedi isleniyor=işleniyor istasyon=istasyon
        ivmeolcer=ivmeölçer ivmeolcersiz=ivmeölçersiz iyi=iyi kabi=kabı kadraji=kadrajı kaldirin=kaldırın
        kalibrasyon=kalibrasyon kalibrasyonu=kalibrasyonu kalibre=kalibre kalibreli=kalibreli
        kamerasiyla=kamerasıyla kapali=kapalı kapsamli=kapsamlı karanlik=karanlık karismasin=karışmasın
        katalogla=katalogla katalogu=kataloğu kaydedildi=kaydedildi kaydedilemedi=kaydedilemedi kaydir=kaydır
        kaynak=kaynak kenari=kenarı kipirdadi=kıpırdadı kirilma=kırılma kirilmasi=kırılması kirliligi=kirliliği
        kisa=kısa kismi=kısmı kitaba=kitaba klasik=klasik kucuk=küçük kucultun=küçültün kullanilacak=kullanılacak
        kullanildi=kullanıldı kullanilir=kullanılır kullanilmaz=kullanılmaz kullanin=kullanın kuzeydogu=kuzeydoğu
        lutfen=lütfen merkezi=merkezi ogle=öğle ogrenmek=öğrenmek okunamadi=okunamadı olasi=olası olc=ölç
        olcegi=ölçeği olcmez=ölçmez olculdu=ölçüldü olculmedi=ölçülmedi olculuyor=ölçülüyor olcum=ölçüm
        olcumler=ölçümler olcumlere=ölçümlere olcumleri=ölçümleri olcumlerin=ölçümlerin olcumlerinde=ölçümlerinde
        olcumu=ölçümü olcumunde=ölçümünde olcun=ölçün olmadi=olmadı olmali=olmalı once=önce ondalik=ondalık
        onerilir=önerilir ornek=örnek ortalandi=ortalandı ortalayin=ortalayın ortasinda=ortasında
        ortasindan=ortasından parlamasi=parlaması parmakla=parmakla pozlamayi=pozlamayı reddedildi=reddedildi
        sag=sağ saga=sağa sapmanin=sapmanın sapmasi=sapması sapmasini=sapmasını sapti=saptı sayilmadi=sayılmadı
        sec=seç secildi=seçildi secilemedi=seçilemedi secilen=seçilen secilmedi=seçilmedi secin=seçin
        sekilde=şekilde sensor=sensör sensorle=sensörle sensorler=sensörler sensoru=sensörü sifir=sıfır
        sifirla=sıfırla sifirlandi=sıfırlandı simdi=şimdi sinirlari=sınırları sonuc=sonuç sonucu=sonucu sure=süre
        surerken=sürerken takim=takım takimyildiz=takımyıldız tamam=tamam titredi=titredi titremeye=titremeye
        tum=tüm tusuna=tuşuna tutarlilik=tutarlılık tutarsiz=tutarsız ufkun=ufkun ust=üst ustte=üstte
        ustunde=üstünde uyari=uyarı uygulamanin=uygulamanın uygulamayi=uygulamayı uygulandi=uygulandı
        uygulanir=uygulanır uyusmadi=uyuşmadı uyusmuyor=uyuşmuyor varsayim=varsayım vektor=vektör veri=veri
        verisi=verisi yakin=yakın yakini=yakını yakinlastir=yakınlaştır yanlis=yanlış yansima=yansıma
        yansimasi=yansıması yaslayin=yaslayın yatirin=yatırın yavasca=yavaşça yayilma=yayılma yeni=yeni
        yerdeyseniz=yerdeyseniz yesil=yeşil yildiz=yıldız yildizla=yıldızla yildizlar=yıldızlar
        yildizlari=yıldızları yon=yön yone=yöne yonler=yönler yonleri=yönleri yonteme=yönteme yontemi=yöntemi
        yonu=yönü yukari=yukarı yuksekken=yüksekken yuksekligi=yüksekliği yukseklik=yükseklik
        yukselince=yükselince yuzden=yüzden yuzdesi=yüzdesi zayif=zayıf
    """.split(Regex("\\s+")).filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }
}
