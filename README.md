<div align="center">

# DeskTunnel

**Şehirler arası uzak masaüstü. Tek `.exe` ile paylaşan, bağlanan ve aracı sunucu.**

</div>

---

## İndir

[DeskTunnel.exe (Windows)](https://github.com/FaikStark/DeskTunnel/releases/download/windows/DeskTunnel.exe)

Kurulum yok: indir, çalıştır. Windows "bilinmeyen yayıncı" uyarısı verebilir (dosya imzasız). "Daha fazla bilgi → Yine de çalıştır" de.

## Nasıl çalışır?

Aynı `.exe` üç iş yapar. Açılışta birini seçersin:

| Mod | Ne yapar |
|---|---|
| **Ekranımı paylaş** | Bu bilgisayarın ekranını gösterir. İstersen karşı tarafın fare ve klavyeyle kontrol etmesine izin verirsin. |
| **Başka bilgisayara bağlan** | Paylaşılan ekranı görür ve kontrol eder. |
| **Sunucu kur** | Bu bilgisayar aracı sunucu olur. İki taraf buradan tanışır, sonra doğrudan bağlanır. |

Ekran görüntüsü ve kontrol, iki bilgisayar arasında WebRTC ile **şifreli ve doğrudan** gider. Aracı sunucu yalnızca bağlantı bilgisini iletir.

### Bağlanma yöntemleri (ikisi de ücretsiz)

1. **Kod ile (sunucusuz).** Paylaşan bir kod üretir, bağlanan kişiye mesajla gönderir. Bağlanan cevap kodunu üretir, geri gönderir. Hiçbir sunucu gerekmez.
2. **Sunucu ile.** Sunucu modunu çalıştıran bir bilgisayar adresini verir. Paylaşan bir oda kodu açar, bağlanan o kodla girer. Paylaşan her bağlantıyı onaylar.

> **Sınırlar:** Doğrudan bağlantı her ağda kurulamaz (bazı okul, şirket ve mobil veri ağları engeller). Bu durumda sunucu yöntemini ya da bir VPN kullan. Farklı şehirden sunucuya bağlanmak için sunucu bilgisayarın modeminde port yönlendirme gerekebilir.

## Güvenlik

- Sunucu adresi, parola ve anahtar koda yazılmaz. Adresi uygulamada sen girersin.
- Sunucu yönteminde paylaşan her bağlantıyı **onaylar**. Kod yönteminde kodu sen verirsin.
- Paylaşırken ekranın üstünde kırmızı bir uyarı çubuğu görünür, tek tuşla kesebilirsin.
- Kontrolü kapatıp yalnızca izlemeye izin verebilirsin.
- Yalnızca kendi bilgisayarında ya da sahibinin izniyle kullan.

## Bilinen eksikler

- Ses aktarımı, dosya aktarımı ve pano paylaşımı yok.
- Ctrl+Alt+Del gönderilemez. Yönetici yetkili pencereler ve kilit ekranı kontrol edilemeyebilir.
- Klavye, paylaşan bilgisayarın tuş düzenine göre çalışır (Türkçe Q klavye ile test edilmedi).
- Çok ekranlı kurulumda yalnızca ana ekran paylaşılır.
- Windows dışında çalışmaz. Uzaktan kontrol (fare/klavye) Windows'a özeldir.

## Derleme

`.exe` dosyası GitHub Actions'ta derlenir (Actions → Windows → Run workflow), yerel `npm install` gerekmez. Dosya Releases bölümüne yüklenir.

## Teknoloji

Electron, WebRTC, bağımlılıksız WebSocket aracı sunucusu (Node).
