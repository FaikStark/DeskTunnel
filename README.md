<div align="center">

# DeskTunnel

**Şehirler arası uzak masaüstü bağlantısı. Tek `.exe` ile sunucu ve uygulama.**

</div>

---

> **Durum: geliştirme aşamasında.** Aşağıdaki özellikler hedeflenen tasarımdır, henüz hepsi çalışmaz. Çalışan sürüm hazır olunca indirme bağlantıları bu sayfaya eklenecek.

## Nedir?

DeskTunnel, TightVNC gibi bir bilgisayarın ekranını başka bir şehirden görmeyi ve kontrol etmeyi sağlayan uzak masaüstü uygulamasıdır. Kurulum ve ayar karmaşası olmasın diye tek bir `.exe` dosyasıyla çalışır.

## Tasarım

- **Tek exe, iki mod.** Açılışta "Sunucu" ya da "Uygulama" seçilir. Sunucu modu bağlantı aracılığını yapar, uygulama modu ekranı paylaşır ya da başka bir ekrana bağlanır.
- **Doğrudan bağlantı.** Ekran görüntüsü ve kontrol, bilgisayarlar arasında WebRTC ile şifreli gider. Sunucu yalnızca iki tarafı tanıştırır.
- **Şehirler arası kullanım.** NAT arkasındaki bilgisayarlar da bağlanabilsin diye aracı sunucu kullanılır.
- **Eşleştirme koduyla bağlantı.** Bağlanmak için karşı taraftaki kodu girmek yeterlidir.
- **Kurulum gerektirmez.** İndir, çalıştır.

## Güvenlik ilkeleri

- Sunucu adresi, parola ve anahtarlar koda yazılmaz. Kullanıcı kendi sunucusunun adresini uygulamada girer.
- Bağlantı için her seferinde karşı tarafın onayı ya da eşleştirme kodu gerekir.
- Kendi bilgisayarında ya da yetkin olduğun bilgisayarlarda kullan.

## Derleme

`.exe` dosyası bilgisayarına bir şey kurmadan GitHub Actions üzerinde derlenir. Hazır dosya "Releases" bölümüne yüklenir.

## Teknoloji

Electron, WebRTC, WebSocket (aracı sunucu).

## Yol haritası

- [ ] Aracı sunucu (eşleştirme)
- [ ] Ekran paylaşımı
- [ ] Uzaktan klavye ve fare kontrolü
- [ ] Tek exe içinde sunucu ve uygulama modu
- [ ] Windows için otomatik derleme (GitHub Actions)
- [ ] Logo ve arayüz
