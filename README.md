<p align="center">
  <img src="docs/images/logo.png" width="220" alt="Blackdey">
</p>

<h1 align="center">Blackdey · بلک دی</h1>

<p align="center">
  <a href="https://github.com/luciferee6ih/blackdey/releases/latest"><img src="https://img.shields.io/github/v/release/luciferee6ih/blackdey?label=release&color=B3001B" alt="release"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="android">
  <img src="https://img.shields.io/badge/ABI-arm64--v8a%20%7C%20armeabi--v7a-555" alt="abi">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0-blue" alt="license"></a>
  <a href="https://t.me/theacproject"><img src="https://img.shields.io/badge/Telegram-@theacproject-26A5E4?logo=telegram&logoColor=white" alt="telegram"></a>
</p>

<p align="center"><a href="#فارسی">فارسی</a> · <a href="#english">English</a></p>

<p align="center">
  <img src="docs/images/home-on-dark.webp" width="200">
  <img src="docs/images/tab-engines-dark.webp" width="200">
  <img src="docs/images/page-configs-dark.webp" width="200">
  <img src="docs/images/page-settings-dark.webp" width="200">
</p>

---

<div dir="rtl" id="فارسی">

## فارسی

**بلک دی** یک کلاینت VPN اندروید، فارسی و راست‌به‌چپ است که چند موتور اتصال را در یک برنامه جمع کرده و خودش بهترین راه را برای شبکه‌ی شما پیدا می‌کند. به یاد ۱۸ و ۱۹ دی.

### نسخه‌ی فعلی: ۱.۰.۵
[دانلود Blackdey 1.0.5 (نسخه‌ی universal)](https://github.com/luciferee6ih/blackdey/releases/download/v1.0.5/Blackdey-1.0.5-universal.apk) · [همه‌ی فایل‌ها در Releases](https://github.com/luciferee6ih/blackdey/releases/latest)

تازه‌ها:
- رفع مشکلات WARP و DIRECT
- فایروال دستی
- ۱۸ موتور داخل خود برنامه دانلود می‌شوند و دیگر به نصب APK جداگانه نیازی نیست
- رفع مشکلات پایداری

### موتورها
- **Auto**: موتورها را به ترتیب امتحان می‌کند و راهی را که روی شبکه‌ی شما جواب داده به خاطر می‌سپارد.
- **Xray**: کانفیگ و اشتراک خودتان (VLESS، VMess، Trojan، Shadowsocks، Reality، WS، gRPC و …).
- **Firefox VPN**: با حساب رایگان فایرفاکس، همراه روش‌های ضدفیلتر (TLS fragment، record fragment، IP تمیز) و حالت‌های HTTP/1.1، HTTP/2 و HTTP/3.
- **Cloudflare WARP**، **Psiphon**، **Psiphon + WARP** و گزینه‌ی **WARP داخل WARP** (یک تونل WireGuard دوم از داخل تونل اول)
- **Geph**: رایگان و بدون ایمیل، رمز یا فایل؛ برنامه بار اول خودش یک حساب ناشناس رایگان Geph می‌سازد. ورود با کد حساب Geph خودتان هم ممکن است. انتخاب کشور خروجی (برای حساب رایگان فقط کشورهای رایگان)، «خودکار» بر اساس کمترین پینگ اندازه‌گیری‌شده، و سایت‌های ایرانی (.ir) بیرون از تونل.
- **Tor + WebTunnel** با انتخاب کشور خروجی
- **WireGuard**: کانفیگ خودتان، Proton VPN، Windscribe
- **Direct** و **DNS گیم**

### امکانات
- اشتراک خصوصی با نمایش حجم مصرفی، حجم کل و تاریخ انقضا، به‌روزرسانی یکجا و حذف گروهی
- انتخاب مکان با پرچم، پینگ، علاقه‌مندی‌ها و مکان‌های اخیر
- برنامه‌های خارج از تونل (Split tunnel)
- تست سرعت، تست مسیر، سازنده‌ی SNI و لاگ زنده
- به‌روزرسانی داخل برنامه از همین مخزن

### دانلود و نصب
آخرین نسخه را از بخش [Releases](https://github.com/luciferee6ih/blackdey/releases/latest) بگیرید و برای گوشی‌های ۶۴ بیتی فایل `Blackdey-<نسخه>-arm64-v8a.apk` و برای گوشی‌های ۳۲ بیتی قدیمی‌تر `Blackdey-<نسخه>-armeabi-v7a.apk` را نصب کنید (اندروید ۷ به بالا). اگر مطمئن نیستید، فایل `Blackdey-<نسخه>-universal.apk` روی همه‌ی گوشی‌ها نصب می‌شود.

### پشتیبانی
- کانال: [@theacproject](https://t.me/theacproject)
- گروه حل مشکلات: [t.me/theacprojectgp](https://t.me/theacprojectgp)

موقع گزارش مشکل، از داخل برنامه «گزارش مشکل» را بزنید و لاگ را بفرستید.

### ساخت از سورس
ساخت فقط با GitHub Actions انجام می‌شود (`.github/workflows/build.yml`). برای جزئیات فنی `docs/HANDOFF.md` و برای موتور Geph `docs/GEPH.md` را ببینید. موتور Geph (`libgeph.so`) در همان CI از سورس عمومی Geph (geph5-client v0.5.5) ساخته می‌شود.

### مجوز
این برنامه تحت مجوز GNU AGPL-3.0 منتشر می‌شود. اطلاعیه‌ها در `LICENSE`، `NOTICE.md` و `THIRD_PARTY_NOTICES.md` آمده‌اند. نام، آرم و تصاویر «بلک دی» جزو مجوز کد نیستند.

</div>

---

<div id="english">

## English

**Blackdey** is a Persian-first (RTL) Android VPN client that bundles several connection engines in one app and picks the route that works on your network. Named in memory of 18–19 Dey.

### Current version: 1.0.5
[Download Blackdey 1.0.5 (universal APK)](https://github.com/luciferee6ih/blackdey/releases/download/v1.0.5/Blackdey-1.0.5-universal.apk) · [All files on Releases](https://github.com/luciferee6ih/blackdey/releases/latest)

What's new:
- WARP and DIRECT fixes
- Manual firewall
- 18 engines are downloaded inside the app, no separate APK needed
- Stability fixes

### Engines
- **Auto**: tries engines in order and remembers what worked on your network.
- **Xray**: your own configs and subscriptions (VLESS, VMess, Trojan, Shadowsocks, Reality, WS, gRPC, …).
- **Firefox VPN**: free Firefox account, with anti-censorship methods (TLS fragment, record fragment, clean IP) and HTTP/1.1, HTTP/2, HTTP/3 modes.
- **Cloudflare WARP**, **Psiphon**, **Psiphon + WARP**, and a **WARP-in-WARP** option (a second WireGuard tunnel inside the first)
- **Geph**: free, no e-mail, password or file; on first use the app makes an anonymous free Geph account itself. Signing in with your own Geph account code also works. Exit-country picker (free exits only on a free account), "automatic" by lowest measured latency, and Iranian (.ir) sites kept outside the tunnel.
- **Tor + WebTunnel** with exit-country selection
- **WireGuard**: your own config, Proton VPN, Windscribe
- **Direct** and **Game DNS**

### Features
- Private subscriptions with used/total data and expiry, refresh-all and bulk delete
- Location picker with flags, ping, favourites and recents
- Split tunnelling (apps outside the tunnel)
- Speed test, route test, SNI builder and live log
- In-app updates from this repository

### Download
Get `Blackdey-<version>-arm64-v8a.apk` (64-bit phones) or `Blackdey-<version>-armeabi-v7a.apk` (older 32-bit phones) from [Releases](https://github.com/luciferee6ih/blackdey/releases/latest). If unsure, `Blackdey-<version>-universal.apk` works on all phones. Android 7.0+. The in-app updater picks the right one.

### Support
- Channel: [@theacproject](https://t.me/theacproject)
- Help group: [t.me/theacprojectgp](https://t.me/theacprojectgp)

### Building
Builds run only in GitHub Actions (`.github/workflows/build.yml`). See `docs/HANDOFF.md` for technical notes and `docs/GEPH.md` for the Geph engine. Geph (`libgeph.so`) is built in the same CI from Geph's public source (geph5-client v0.5.5).

### License
Released under GNU AGPL-3.0. See `LICENSE`, `NOTICE.md` and `THIRD_PARTY_NOTICES.md`. The Blackdey name, logo and artwork are not covered by the code licence.

</div>
