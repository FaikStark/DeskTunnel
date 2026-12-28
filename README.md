<div align="center">

# DeskTunnel

**Şehirler arası uzak masaüstü. Tek `.exe` ile paylaşan, bağlanan ve aracı sunucu.**

</div>

---

## İndir (0.4.0)

| Cihaz | İndir |
|---|---|
| Windows | [DeskTunnel.exe](https://github.com/FaikStark/DeskTunnel/releases/download/windows/DeskTunnel.exe) |
| Android 8+ | [DeskTunnel.apk](https://github.com/FaikStark/DeskTunnel/releases/download/android/DeskTunnel.apk) |

Windows "bilinmeyen yayıncı" uyarısı verebilir: "Daha fazla bilgi → Yine de çalıştır". Android'de "bilinmeyen kaynak" iznini ver. İmza anahtarı ayarlanmadıysa her yeni APK için eskisini kaldırman gerekir.

## Kim kimi yönetebilir?

| Yön | 10 haneli kod | Sunucu ile | USB kablo |
|---|---|---|---|
| PC → PC | ✓ | ✓ | |
| PC → Telefon | ✓ | ✓ | ✓ (internetsiz) |
| Telefon → PC | ✓ | ✓ | |
| Telefon → Telefon | ✓ | ✓ | |

### USB kablo (PC → Telefon)

1. Telefonda Geliştirici seçenekleri > **USB hata ayıklama** açık olsun.
2. Telefonda DeskTunnel > **USB kablo ile PC** > **USB modunu başlat**.
3. PC'de DeskTunnel > **USB kablo ile telefon**, telefondaki 6 haneli kodu yaz.

### Telefonu yönettirmek için

Ayarlar > Erişilebilirlik > **DeskTunnel** açık olmalı. Açılmıyorsa: Uygulama bilgisi > ⋮ > "Kısıtlanmış ayarlara izin ver". İzin verilmezse karşı taraf yalnızca izler.

**Az internet modu:** paylaşan tarafta işaretlenir, veri kullanımını düşürür.

## Nasıl çalışır?

Aynı `.exe` üç iş yapar. Açılışta birini seçersin:

| Mod | Ne yapar |
|---|---|
| **Ekranımı paylaş** | Bu bilgisayarın ekranını gösterir. İstersen karşı tarafın fare ve klavyeyle kontrol etmesine izin verirsin. |
| **Başka bilgisayara bağlan** | Paylaşılan ekranı görür ve kontrol eder. |
| **Sunucu kur** | Bu bilgisayar aracı sunucu olur. İki taraf buradan tanışır, sonra doğrudan bağlanır. |

Ekran görüntüsü ve kontrol, iki bilgisayar arasında WebRTC ile **şifreli ve doğrudan** gider. Aracı sunucu yalnızca bağlantı bilgisini iletir.

### Bağlanma yöntemleri (ikisi de ücretsiz)

1. **10 haneli kod ile.** Paylaşan cihaz bir kod gösterir, bağlanan yazar, paylaşan **İzin ver** der. İnternet gerekir: iki taraf ücretsiz [ntfy.sh](https://ntfy.sh) servisi üzerinden tanışır. Mesajlar koddan türetilen anahtarla şifrelenir; ekran görüntüsü bu servisten geçmez.
2. **Telefon sunucu.** Kontrol edilecek telefonda **Bu telefonu sunucu yap** de; ekrandaki adresi ve oda kodunu diğer cihaza yaz. Aynı Wi-Fi'da internet gerekmez.
3. **PC sunucusu.** Sunucu modunu çalıştıran bilgisayarın adresi ve oda kodu kullanılır. Aynı ağda internetsiz çalışır.

> **Sınırlar:** Doğrudan bağlantı her ağda kurulamaz (bazı okul, şirket ve mobil veri ağları engeller). Bu durumda sunucu yöntemini ya da bir VPN kullan. Farklı şehirden sunucuya bağlanmak için sunucu bilgisayarın modeminde port yönlendirme gerekebilir.

## Güvenlik

- Sunucu adresi, parola ve anahtar koda yazılmaz. Adresi uygulamada sen girersin.
- Her iki yöntemde de paylaşan bağlantıyı **onaylar**.
- Paylaşırken ekranın üstünde kırmızı bir uyarı çubuğu görünür, tek tuşla kesebilirsin.
- Kontrolü kapatıp yalnızca izlemeye izin verebilirsin.
- Yalnızca kendi bilgisayarında ya da sahibinin izniyle kullan.

## Bilinen eksikler

- Ses aktarımı, dosya aktarımı ve pano paylaşımı yok.
- Ctrl+Alt+Del gönderilemez. Yönetici yetkili pencereler ve kilit ekranı kontrol edilemeyebilir.
- Klavye, paylaşan bilgisayarın tuş düzenine göre çalışır (Türkçe Q klavye ile test edilmedi).
- Çok ekranlı kurulumda yalnızca ana ekran paylaşılır.
- PC sürümü Windows içindir. Telefonda dokunma, parmak kaldırılınca uygulanır (sürükleme anlık izlenmez); ses ve çoklu dokunma yoktur.
- Android her paylaşımda ekran yakalama onayı ister; güvenli ekranlar (banka uygulamaları vb.) siyah görünür.

## Derleme

`.exe` dosyası GitHub Actions'ta derlenir (Actions → Windows → Run workflow), yerel `npm install` gerekmez. Dosya Releases bölümüne yüklenir.

## Teknoloji

Electron, Android (Java), WebRTC, adb, bağımlılıksız WebSocket aracı sunucusu (Node).
