# Genius TV Launcher

**Türkçe** | [English](README.en.md)

Android TV ve Google TV için reklamsız, sade bir ana ekran. Evdeki akıllı cihazları da buluta gitmeden, ev ağından yönetir.

![Ana ekran](docs/screenshots/tr/home.png)

> Denenen cihazlar:
> - Xiaomi Mi Box S 2. nesil (Google TV, Android 14)
> - Xiaomi Mi Box S 1. nesil (Android TV, Android 9)
> - Xiaomi Mi TV Stick 1080p (Android TV, Android 9)
> - Xiaomi Mi TV Stick 4K (Android TV, Android 11)
>
> Android 8.0 ve üzeri diğer Android TV cihazlarında da çalışması beklenir, ama denenmedi.

## Özellikler

- **Vitrin** günün saatine göre selam verir ve odaktaki uygulamanın adını büyük yazıyla gösterir. Arka plan rengi varsayılan olarak uygulamanın simgesinden alınır.
- Yeni kurulan **uygulamaların** kartı kendiliğinden gelir. Kartta OK'e basılı tutunca açılan menüden kartı taşıyabilir, gizleyebilir, kilitleyebilir, rengini değiştirebilir veya otomatik rengine dönebilirsiniz. Kurulu uygulamalar için **Uygulama bilgisi**, **Önbelleği temizle** (Android 14 ve üzeri, TV destekliyorsa), **Zorla durdur** ve kullanıcı uygulamaları için **Kaldır** da buradan açılır; PIN ile kilitli kartlarda **Önbelleği temizle**, **Zorla durdur** ve **Kaldır** gösterilmez. Gizlenen kartlar **Genius ayarları → Gizli uygulamalar**'dan geri getirilir.
- **Dosyalar** boş alanı gösterir. Dahili paylaşılan depolama ve takılı USB belleklerdeki dosya ve klasörler gezilir, yeniden adlandırılır ve silinir. Video, müzik ve resimler launcher'ın içinde açılır. Video oynatıcı, aynı klasördeki `.srt`, `.vtt`, `.ass` ve `.ssa` altyazı dosyalarını yükler, UTF-8 olmayan dosyalarda Türkçe Windows-1254 kodlamasını algılar, varsa Türkçe altyazı parçasını kendiliğinden seçer ve oynatıcı denetimlerinde altyazı menüsü (seçenekler arasında **Kapalı** dahil) sunar. Video ve müzikte kaldığınız yer hatırlanır; **Baştan başlat** ile başa dönebilirsiniz. Uyumlu bir uygulama varsa **Başka uygulamayla aç** seçeneği görünür. APK'lar onaydan sonra kurulur; bir yedek dosyasını açtığınızda geri yükleme ekranı açılır. **Telefondan dosya al** bir QR kod ve adres gösterir. Aynı ağdaki telefon veya bilgisayardan sayfayı açıp dosyaları seçin. Dosyalar uygulama kurmadan İndirilenler klasörüne gelir. Aktarım sırasında paneli açık tutun. Dosyalar kartı da uygulama kartları gibi gizlenebilir veya kilitlenebilir.
  - **Temizlik** Dosyalar'dan veya üst şeritteki süpürge düğmesinden açılır. **Tüm depolama alanları**'nda ya da seçtiğiniz bir bellekte büyük dosyaları (100 MB ve üzeri), gereksiz dosyaları ve boş klasörleri bulur. Önceden seçilen öğeleri gözden geçirin. Silmek istediğiniz büyük dosyaları, yedek dosyalarını ve kurulum dosyalarını kendiniz seçin. **Seçilenleri sil**'e basıp onaylayın. Panel, açılan alanı ve varsa silinemeyen öğelerin sayısını gösterir. Dosyalar kilitliyse süpürge kısayolu da PIN sorar.
- **Uygulama kilidi** için 4 haneli PIN kumandanın yön tuşlarıyla girilir. PIN'i **Genius ayarları → Uygulama kilidi**'nden belirleyebilir, değiştirebilir veya kilidi kapatabilirsiniz. Kart menüsünden ilk kez **Kilitle** seçildiğinde de PIN belirlenebilir. PIN, Genius ayarlarını ve telefondan kumanda panelini de korur. TV'de yalnızca PIN'in tuzlu özeti saklanır. Beş yanlış denemeden sonra 30 saniye beklenir.
- **Çocuk modu** (**Genius ayarları → Çocuk modu**) ana ekranda yalnızca seçtiğiniz izinli uygulamaları gösterir. Açmak için 4 haneli PIN gerekir (henüz belirlenmemişse kurulum sırasında oluşturulur); çıkmak veya **Genius ayarları**'nı açmak için de PIN istenir. Çocuk modu açıkken üst şeritteki kısayollar (Wi-Fi, Bluetooth, Görüntü ve ses, Temizlik, TV ayarları, Telefondan kumanda, Güç, RAM ve Evim), akıllı ev kartları, Dosyalar, kart uzun basma menüleri ve ekran koruyucu kısayolu gizlenir. Atanmış kumanda tuşları ve telefondan kumanda da çocuk moduna uyar: izin verilmeyen uygulamalar, bağlantılar, akıllı ev kontrolleri ve kameralar engellenir.
- Desteklenen bir **kumanda tuşu**, başka bir uygulama açıkken de seçtiğiniz uygulamayı veya **Ana ekran**'ı açabilir, **Şimdi uyut** ile kutuyu uyutabilir; tam sürümde bir akıllı ev cihazını (Tuya priz/röle veya Dyson hava temizleyici) açıp kapatabilir ya da bir Eufy kamerayı tam ekran açabilir. **Genius ayarları → Kumanda tuşları → Tuş ata**'yı açın, Netflix, YouTube veya Apps gibi bir kısayol tuşuna basıp hedefini seçin. Var olan bir atamayı seçerek değiştirebilir veya **Tuşu eski hâline döndür**'ü kullanabilirsiniz. Yön, OK, Geri, Home, ses ve güç tuşları atanamaz. Çocuk modunda yalnızca **Ana ekran**, **Şimdi uyut** ve izinli uygulamalar çalışır.
- **Telefondan kumanda** varsayılan olarak kapalıdır. Üst şeritteki telefon simgesinden **Aç**'ı seçin, ardından aynı ağdaki telefonla QR kodu okutun. Tarayıcıdaki kumandada yön, OK, Geri, Home, oynat/duraklat, ses, sessiz, silme ve Enter tuşları vardır. **Yaz**, Türkçe harfleri de yapıştırır. YouTube gibi kendi klavyesini kullanan uygulamalarda **Tuşla**, harf, rakam ve boşlukları tuş vuruşu olarak gönderir; Türkçe harfler bu modda düz karşılıklarına çevrilir. Aynı sayfadan **TV'ye gönder** ile TV'de açılacak `http://`/`https://` bağlantıları gönderebilir (YouTube bağlantıları YouTube uygulamasında açılır), ana ekrandaki **Uygulamalar**'ı başlatabilir (PIN ile kilitli olanlar açılamaz) ve tam sürümde **Akıllı ev** altından Tuya priz ve röleleri açıp kapatabilirsiniz. Çocuk modunda yalnızca izinli uygulamalar açılabilir ve akıllı ev kontrolleri gizlenir. **Eşleşmeyi sıfırla** eski bağlantıyı geçersiz kılar. TV'nin adresi değişirse kodu yeniden okutun.
- Saatin altındaki **hava durumu** kartı, veri geldiğinde anlık durumu ve sonraki dört saati gösterir. OK'e basınca saatlik ve 7 günlük tahmin, yağış olasılığı, hissedilen sıcaklık, nem, rüzgâr, gün doğumu ve gün batımı açılır. Panelde **Şehri değiştir**'den veya **Genius ayarları → Hava durumu şehri**'nden şehir arayabilirsiniz. Veriler [Open-Meteo](https://open-meteo.com)'dan gelir.
- **Akıllı ev** kartlarında Tuya priz ve röleler, Dyson hava temizleyiciler ve Eufy kameralar sağ üstte görünür. OK'e basılı tutarak kartı taşıyabilir, yeniden adlandırabilir veya asıl adına döndürebilirsiniz. **Genius ayarları → Evim widget'ı**'ndan 3–6 kartlık sınır seçilir. Cihaz sayısı sınırı aşarsa bir kartın yerini **Diğer** alır ve **Tüm cihazlar** panelini açar.
- Eufy **kamera** kartı tam ekran RTSP canlı yayını açar. Ses kapalı başlar, OK ile açılıp kapatılır. Desteklenen Pan & Tilt kameralar yön tuşlarıyla döndürülür.
- **Kurulum sihirbazı** TV'nin ADB izni, Home tuşu, gereksiz uygulamaları kaldırma ve bitiş için dört görselli ekran gösterir. Sihirbaz, Home tuşu değişikliğini ve kaldırdığı uygulamaları geri alınabilmeleri için kaydeder.
- **Üst şerit** saati ve tarihi TV'nin biçiminde, Wi-Fi ve Bluetooth durumuyla birlikte gösterir. **Wi-Fi** ve **Bluetooth aksesuarları** kısayolları buradadır. **Görüntü ve ses** TV'nin ses ayarlarını açar. Dişli TV ayarlarını, sürgü simgesi **Genius ayarları**'nı açar. **Güç** düğmesi **Şimdi uyut**, **Uyku zamanlayıcısı** (15, 30, 45, 60 veya 90 dk; kalan süre üst şeritte gösterilir, istendiğinde **Zamanlayıcıyı iptal et** ile iptal edilebilir ve başka bir uygulama açıkken de çalışır) ve onaydan sonra **Yeniden başlat** seçeneklerini içeren güç menüsünü açar. Sistem kısayollarının ilgili sayfası açılamazsa TV'nin ana ayarları açılır.
- Üst şeritteki **RAM** göstergesi bellek kullanımını gösterir. **⚡ Boşalt** arka plan süreçlerini kapatır ve boşalan RAM'i gösterir. TV USB hata ayıklama izni isterse önce **Her zaman izin ver** kutusunu işaretleyin.
- **Yedekle ve geri yükle** (**Genius ayarları → Yedekle ve geri yükle**) launcher ayarlarını ve kumanda tuşu atamalarını **İndirilenler** klasörüne veya takılı bir USB belleğe yedekler. **Geri yükle**, İndirilenler'deki ve takılı USB belleklerdeki yedekleri listeler; Dosyalar'dan bir yedek dosyasını açtığınızda da geri yükleme sunulur. Tam sürümde **Akıllı evi dahil et** isteğe bağlıdır ve seçildiğinde yedek en az 8 karakterlik bir parolayla şifrelenir (Lite sürümü geri yüklerken akıllı ev bölümünü atlar). Geri yüklemeden sonra çocuk modu her zaman kapalı başlar.
- **Güncellemeler** GitHub Releases'tan gelir. Launcher çalışırken açılıştan kısa süre sonra ve her sekiz saatte bir yeni sürüm aranır. Ana ekran kartındaki **Güncelle** sürüm notlarını açar, **Yoksay** o sürümün kartını gizler. Genius ayarlarında **Hakkında → Güncellemeleri denetle**'yi veya Hakkında'nın yerini aldığında **Güncelleme var** kartını açın. **Güncelle** ile onaylayınca APK indirilir, GitHub'ın verdiği SHA-256 özetiyle doğrulanır, bu uygulamaya ait daha yeni bir sürüm olduğu denetlenir ve TV'nin ADB'siyle kurulur. Aynı paket, aynı anahtarla imzalanmış bir sürüme güncellenirse ayarlar ve cihazlar korunur.
- **Ekran koruyucu**: Google TV'deki gibi ana ekranda Geri tuşuna art arda iki kez basınca başlar.
- Türkçe ve İngilizce; sistem dilini izler.

![Hava durumu](docs/screenshots/tr/weather.png)

![Akıllı ev](docs/screenshots/tr/smart-home.png)

![Dosyalar](docs/screenshots/tr/files.png)

![Temizlik](docs/screenshots/tr/cleanup.png)

## Akıllı ev

Tam sürümde üst şeritten **Evim → Cihaz ekle**'yi açın. Henüz cihaz yoksa **Evim** doğrudan cihaz türü seçimine gider. Yeniden adlandırmak, yeniden bağlanmak veya TV'den kaldırmak için **Akıllı ev** panelinde cihazı seçin.

![Cihaz ekle](docs/screenshots/tr/add-device.png)

- **Tuya · Smart Life** için kullanıcı kodunu yazıp TV'deki QR kodu Smart Life uygulamasıyla okutun, ardından eklemek istediğiniz cihazları seçin. TV cihazları ev ağında bulur, adresleri değişirse yeniden arar. Röle kartında OK, röleyi açıp kapatır. Cihazı yeniden kurduysanız **Yeniden bağlan**'ı kullanıp cihazı tekrar seçerek anahtarını yenileyin.
- **Dyson** hava temizleyiciyi MyDyson hesabıyla (e-posta, Dyson'ın gönderdiği kod ve şifre) veya cihazın etiketindeki Wi-Fi adı ve şifreyle ekleyin. TV cihazı ev ağında mDNS ile bulur. Modele göre kartta sıcaklık, nem ve hava kalitesi görünür. Panelden cihazı açıp kapatabilir, otomatik modu, fan hızını, ısıtmayı ve hedef sıcaklığı ayarlayabilirsiniz.
- **Eufy kamera**: Önce Eufy uygulamasında **Kamera Ayarları → Genel → Depolama → NAS (RTSP)**'yi açıp bir kullanıcı adı ve parola belirleyin. Sonra TV'de kullanıcı adı ve parolayı yazın; TV kamerayı ev ağında kendisi bulur, bulamazsa IP adresini sorar. Döndürme için hesap gerekmez.

## Güvenlik

- Cihazlar **ev ağından** yönetilir. Tuya ve MyDyson hesabıyla giriş, cihaz hesaptan eklenirken veya yeniden bağlanırken kullanılır.
- Hesap şifreleri ve bulut jetonları yalnızca giriş sırasında kullanılır. Yerel kontrol için gereken cihaz bilgileri (Tuya `local_key`, Dyson MQTT şifresi, Eufy RTSP parolası) TV'de, uygulamanın özel depolamasında Android Keystore anahtarıyla (AES-256-GCM) şifreli olarak durur. Mevcut kayıtlar güncellemeden sonraki ilk açılışta otomatik taşınır, cihazları yeniden eklemek gerekmez; Keystore anahtarı kaybolursa uygulama cihazları yeniden eklemenizi ister.
- **Launcher'ın ADB bağlantısı TV'nin içinde kalır** (`127.0.0.1:5555`). Tüm işlemler tek bir paylaşılan bağlantıyı kullandığından **Her zaman izin ver** işaretlendiğinde TV izni bir kez ister. Launcher kaldırıldıktan sonra da **Geliştirici seçenekleri**'nden USB hata ayıklama izinlerini iptal edebilirsiniz.
- **Kumanda tuşları** için bir erişilebilirlik servisi tuş basışlarını yakalar. Ekran içeriği okunmaz. Tarayıcıdan kumanda ve dosya alma, yerel ağda eşleşme anahtarı içeren bağlantılar kullanır ve isteklerin yerel adresten ve aynı kaynaktan geldiğini doğrular.
- **Yedekler**: Akıllı evi içeren yedekler en az 8 karakterlik bir parolayla şifrelenir (PBKDF2 + AES-256-GCM). Akıllı evsiz yedekler şifresiz JSON olarak kaydedilir ancak PIN özetini ve telefon kumandası anahtarını içerebileceğinden başkalarıyla paylaşılmamalıdır.
- Kamera görüntüsü buluta gitmez; ev ağından RTSP ile gelir.
- Cihaz anahtarlarını, hesap bilgilerini ve TV adresinizi Git'e eklemeyin. `secrets/`, `devices.json`, `*.secrets.json`, `local.properties` ve `tools/.tv` `.gitignore` içindedir.

## Gereksinimler

- Android TV ya da Google TV, Android 8.0 veya üzeri
- Home tuşunu değiştirmek, uygulama kaldırmak, önbellek temizlemek ve zorla durdurmak, RAM boşaltmak, dosyalara ve yedeklere erişmek, APK ve uygulama içi güncelleme kurmak, kumanda tuşu atamak, telefondan komut göndermek, ekran koruyucuyu kısayoldan açmak, kutuyu uyutmak (uyku zamanlayıcısı dahil) ve yeniden başlatmak için **USB hata ayıklama**. Kurulum sihirbazı nasıl açılacağını ve izin verileceğini gösterir.

> **Eski Genius Launcher'ı (`dev.evim.tv`) kullanıyorsanız** yeni imza anahtarı ve paket adı (`com.meteciftci.geniustvlauncher`) nedeniyle iki uygulama yan yana kurulur. Yeni APK'yı kurup uygulamalar listesinden açın. Eski uygulamada **Güncelle**'yi deneyip hata gördüyseniz yeni uygulamanın listeye gelip gelmediğine bakın. Eski sihirbazın kaldırdığı uygulamaları veya değiştirdiği uyku ayarlarını geri almak isterseniz önce eski uygulamada **Genius ayarları → Sihirbazın değişikliklerini geri al**'ı kullanın. Yeni uygulama eskisini kaldırmayı sorunca **Kaldır**'ı seçin. ADB izni varsa Genius TV Launcher, Home tuşu eski uygulamadaysa önce onu devralır, sonra eski uygulamayı TV'nin ana kullanıcısından kaldırır. Ayarlarınızı yeniden yapın ve akıllı ev cihazlarınızı tekrar ekleyin.

## Kurulum

### Hazır sürüm

1. **2026.12.0** sürümünün APK dosyalarından birini [Releases](https://github.com/meteciftci/genius-tv-launcher/releases) sayfasından indirin.
   - `genius-tv-launcher-2026.12.0.apk` akıllı ev desteği olan **Genius TV Launcher**
   - `genius-tv-launcher-lite-2026.12.0.apk` aynı ana ekran, Dosyalar, Temizlik, hava durumu ve güncelleme özelliklerine sahip **Genius TV Launcher Lite**

   Akıllı ev desteği tam sürüme özeldir. İki sürüm aynı paket adını kullanır. Aynı anahtarla imzalanmışlarsa biri diğerinin üzerine kurulabilir ve ayarlar korunur. Uygulama içi güncelleme, kurulu sürümün türünü indirir.
2. Bilgisayarda Android SDK Platform-Tools kurulu, TV'de USB hata ayıklama açık olmalı. `192.168.1.50` yerine TV'nin IP adresini, APK adı olarak da indirdiğiniz dosyanın adını yazın.
   ```bash
   adb connect 192.168.1.50:5555
   adb -s 192.168.1.50:5555 install -r genius-tv-launcher-2026.12.0.apk
   ```
   TV bilgisayara izin vermenizi isterse kurulum komutunu çalıştırmadan önce onaylayın.
3. Uygulamalar listesinden **Genius TV Launcher** veya **Genius TV Launcher Lite**'ı açın. İlk açılışta kurulum sihirbazı çıkar.

### Kaynak koddan derleme

JDK 17 ve Android SDK (platform 35, build-tools 34.0.0) gerekir. macOS'te Homebrew ile kurabilirsiniz.

```bash
brew install openjdk@17
brew install --cask android-commandlinetools android-platform-tools
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
sdkmanager "platforms;android-35" "build-tools;34.0.0"
git clone https://github.com/meteciftci/genius-tv-launcher.git
cd genius-tv-launcher
```

`local.properties` dosyasına SDK yolunuzu yazın. Örneğin Apple Silicon Mac'te Homebrew ile kurduysanız şu yolu kullanın.

```
sdk.dir=/opt/homebrew/share/android-commandlinetools
```

Tam sürümde Tuya QR girişini açmak için istemci kimliğini ve şemayı aynı dosyaya yazın. Örneğin [Home Assistant'ın Tuya entegrasyonundaki](https://github.com/home-assistant/core/blob/dev/homeassistant/components/tuya/const.py) herkese açık değerleri kullanabilirsiniz.

```
tuya.clientId=HA_3y9q4ak7g4ephrvke
tuya.schema=haauthorize
```

TV'nin ADB adresini `tools/.tv` dosyasına yazın. Betiklerde bu adresin yerine `DEV` ortam değişkenini de kullanabilirsiniz.

```bash
echo 192.168.1.50:5555 > tools/.tv
```

Tam sürümü derleyip TV'ye yükleyin. Lite sürüm için `lite` yazın. Betik APK'yı kurar, Android'den uygulamayı önceden derlemesini ister ve uygulamayı açar.

```bash
zsh tools/install.sh
zsh tools/install.sh lite
```

Gradle, `tv-full-release.apk` ve `tv-lite-release.apk` dosyalarını sırasıyla `tv/build/outputs/apk/full/release/` ve `tv/build/outputs/apk/lite/release/` altına yazar. Yayın anahtarı yoksa hata ayıklama anahtarını kullanır. Android, kurulu APK ile üzerine kurulacak APK'nın aynı imzaya sahip olmasını ister.

Kartlar arasında gezinirken kare sürelerini ölçmek için Python 3 ile `zsh tools/perf.sh` kullanın. İsteğe bağlı sayı, her yönde kaç kez ilerleyeceğini belirler (varsayılan 12). [Mi Box yardımcı betikleri](tools/mibox/) cihazın durumunu gösterir (`durum.sh`), listedeki uygulamaları kullanıcı 0 için kaldırır (`kaldir.sh`) ve geri yükler (`geri_yukle.sh`).

#### Örnek veriler

Demo modunda şehir olarak İstanbul, örnek kartlar olarak da harf simgeli Netflix, Disney+, HBO Max ve Prime Video gösterilir. TV'de kurulu bazı uygulamalar da listede yer alır. Örnek kartlar ve şehir seçimi launcher süreci kapanana kadar geçerlidir.

```bash
adb shell am start -n com.meteciftci.geniustvlauncher/dev.evim.tv.MainActivity --ez demo true
```

Android 13 ve üzerinde, İngilizce ekran görüntüsü almak için demo modunu açmadan önce `adb shell cmd locale set-app-locales com.meteciftci.geniustvlauncher --locales en-US` komutunu çalıştırın.

## Kullanım

| Kumanda | İşlem |
| --- | --- |
| OK | Kartı, klasörü veya dosyayı aç ya da röleyi aç/kapat |
| OK'e basılı tut | Odaktaki uygulama veya cihaz kartının, dosyanın ya da klasörün menüsünü aç |
| Taşıma modu | Uygulama kartları için sol/sağ, cihaz kartları için yukarı/aşağı. OK veya Geri ile bitir. |
| Home | Genius ana ekran olarak ayarlıysa Dosyalar ve Genius ayarları gibi panelleri kapatıp ana ekrana dön |
| Geri | Paneli kapat; Dosyalar'da bir üst klasöre çık |
| Ana ekranda Geri iki kez | Ekran koruyucuyu başlat |
| Kamerada yön tuşları | Pan & Tilt kamerayı döndür |
| Kamerada OK | Sesi aç/kapat |
| Müzikte OK / sol-sağ | Duraklat / 10 saniye sar |
| Resimde sol-sağ | Klasördeki önceki/sonraki resim |

![Genius ayarları](docs/screenshots/tr/settings.png)

### İlk kurulum sihirbazı

![Kurulum sihirbazı](docs/screenshots/tr/wizard.png)

Dört ekranlı sihirbaz launcher ilk açıldığında çıkar. Yeniden çalıştırmak için **Genius ayarları → Kurulum sihirbazı**'nı açın.

1. **Launcher'ın TV'yi yönetmesine izin verin** ekranı USB hata ayıklamayı nasıl açacağınızı gösterir. TV izin istediğinde önce **Her zaman izin ver** kutusunu işaretleyin, ardından **İzin ver**'e basın. Sihirbaz izni algılar. ADB bağlantısı olmadan **Atla**'yı seçerseniz doğrudan **Hazır** ekranı açılır.
2. Home tuşunu Genius TV Launcher'a vermek için **Home tuşu → Ana ekran yap**'ı, bu adımı geçmek için **Atla**'yı seçin.
3. **Gereksiz uygulamaları kaldırın** ekranı, genel listede bulunan ve TV'de kurulu uygulamaları gösterir. Xiaomi cihazlarda Xiaomi listesi de kullanılır. Listelerde Mi Wallpaper, analiz ve reklam servisleri, Netflix ve Play Filmler gibi örnekler bulunur. Önerilenler seçili gelir. Bağlı olduğunuz Wi-Fi ağını kaydetmiş uygulamalar seçilemez. **… uygulamayı kaldır**, seçilenleri TV'nin ana kullanıcısı için kaldırır ve bu işlem geri alınabilir. Google TTS (`com.google.android.tts`) ve Miracast yardımcısı (`com.xiaomi.wfdsinkhelperservice`) listede yer almaz. Bu adımı da atlayabilirsiniz.
4. **Hazır** ekranında **Tamam**'ı seçerek sihirbazı kapatın.

Sihirbaz değişiklik kaydettiyse **Genius ayarları → Sihirbazın değişikliklerini geri al** kaldırılan uygulamaları geri getirir, sihirbaz Home tuşunu değiştirdiyse geri verir ve varsa kaydedilmiş eski uyku ayarlarını geri yükler. **Genius ayarları → Kaldır ve eski hâline dön**, Home tuşunu sistemin ana ekranına verir ve Genius'u verileriyle birlikte kaldırır. Sihirbazın kaydettiği diğer değişiklikleri de geri almayı seçebilirsiniz.

### Ana ekran (Home tuşu)

Genius TV Launcher ile sistemin ana ekranı arasında geçmek için sihirbazı veya **Genius ayarları → Home tuşu**'nu kullanın. Genius'a geçerken önce sistemin kurulum uygulaması, ardından Google TV veya eski Android TV ana ekranı devre dışı bırakılır. Ekran koruyucu kullanılabilir. Geçiş bağlı olduğunuz Wi-Fi ağını silecekse uygulama işlemi durdurur, başka kayıtlı ağlar silinecekse uyarır. Bilgisayardan, betiklerde ayarladığınız TV adresiyle de geçiş yapabilirsiniz.

```bash
zsh tools/mibox/ana_ekran.sh genius   # Genius TV Launcher
zsh tools/mibox/ana_ekran.sh google   # sistemin ana ekranına geri dön
```

Launcher 5 dakikada 3 kez çökerse ADB üzerinden sistemin ana ekranını geri açmayı dener.

## Bilinen kısıtlar

- **Tuya**: Yerel protokolün 3.3 ve 3.4 sürümleri desteklenir, 3.5 henüz desteklenmez. Tam kontrol yalnızca denenmiş tiplerde var (priz/röle); bilinmeyen cihazlarda aç/kapa ya da yalnızca durum gösterilir. Mama kapları desteklenmez: denenen Xenon X8605 ev ağından gelen mama verme komutunu uygulamıyor, yalnızca Tuya uygulamasından bulut üzerinden mama veriyor.
- **Dyson**: Isıtmalı hava temizleyici (527K) ile denendi; diğer modellerde bazı değerler eksik görünebilir.
- **Eufy** desteği için RTSP yayını gerekir. Döndürme, 1080p RTSP yayını veren Indoor Cam Pan & Tilt (T8410) ile denendi.
- **Uygulama kilidi ve Çocuk modu**: Yalnızca Genius içinde koruma sağlar; kilitli veya izin verilmeyen bir uygulama sesli komutla, başka bir uygulamadan ya da TV ayarlarından yine açılabilir. Çocukların kumandayla rastgele açmasını önlemek içindir. PIN unutulursa bilgisayardan `adb shell pm clear com.meteciftci.geniustvlauncher` ile Genius'un verileri silinir; PIN'le birlikte ayarlar ve akıllı ev cihazları da gider.
- **Dosyalar**'da oynatma, launcher'ın ve TV'nin çözebildiği biçimlere bağlıdır. Çalışan launcher'ın üzerine APK kurulursa launcher kapanır. Uygulamalar listesinden tekrar açın.

## Teşekkür

- Google TV'de ana ekranı değiştirme yaklaşımı için [Free My TV](https://github.com/simbasjungles/free-my-tv) (MIT) projesinden ilham alındı.
- Tuya QR girişi [tuya-device-sharing-sdk](https://github.com/tuya/tuya-device-sharing-sdk)'nın (MIT), Dyson bulut girişi [libdyson-neon](https://github.com/libdyson-wg/libdyson-neon)'un (Apache-2.0) Kotlin'e taşınmış hâlidir.
- Eufy P2P yerel arama ve döndürme komutu [eufy-security-client](https://github.com/bropat/eufy-security-client)'tan (MIT) alındı.
- Kullanılan kütüphaneler: [dadb](https://github.com/mobile-dev-inc/dadb), [ZXing](https://github.com/zxing/zxing), [Media3](https://github.com/androidx/media) (hepsi Apache-2.0).

## Lisans

[MIT](LICENSE)
