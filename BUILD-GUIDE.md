# ULAB Smart Library — APK তৈরির নির্দেশিকা

এই ফোল্ডারটি একটি সম্পূর্ণ Android Studio প্রজেক্ট। এটি থেকে ULAB Smart Library অ্যাপের APK তৈরি হয়।
অ্যাপের ভেতরে লাইব্রেরি অ্যাপের পেজটিই চলে (`app/src/main/assets/index.html`)। ভয়েস সার্চ, পড়ে শোনানো আর
ভয়েস কমান্ড ফোনের নিজস্ব Android স্পিচ ইঞ্জিন দিয়ে কাজ করে, ইংরেজি ও বাংলা দুই ভাষাতেই।

## একবারের প্রস্তুতি
1. কম্পিউটারে **Android Studio** ইনস্টল করুন (developer.android.com/studio থেকে, বিনামূল্যে)।
2. Android Studio প্রথমবার খুললে যা ডাউনলোড করতে বলে (Android SDK), তা করতে দিন। ইন্টারনেট লাগবে।

## APK তৈরি
1. Android Studio → **Open** → এই `ULAB-Smart-Library` ফোল্ডারটি বেছে নিন।
2. নিচে "Gradle sync" শেষ হওয়া পর্যন্ত অপেক্ষা করুন (প্রথমবার কয়েক মিনিট লাগতে পারে)।
3. মেনু থেকে **Build → Build App Bundle(s) / APK(s) → Build APK(s)**।
4. শেষ হলে ডান-নিচে **locate** লিংকে ক্লিক করুন। APK পাবেন:
   `app/build/outputs/apk/debug/app-debug.apk`
5. এই APK ফোনে পাঠিয়ে ইনস্টল করুন। ফোন "Install unknown apps"-এর অনুমতি চাইলে দিন।


## Android Studio ছাড়া APK তৈরি (GitHub দিয়ে, বিনামূল্যে)
কম্পিউটারে কিছু ইনস্টল না করেই GitHub-এর সার্ভার দিয়ে APK বানানো যায়:
1. github.com-এ একটি অ্যাকাউন্ট খুলুন (বিনামূল্যে), তারপর **New repository** → নাম দিন (যেমন `ulab-smart-library`) → **Create**।
2. repository পেজে **uploading an existing file** লিংকে ক্লিক করুন। এই zip খুলে `ULAB-Smart-Library` ফোল্ডারের **ভেতরের সব ফাইল ও ফোল্ডার** টেনে ছেড়ে দিন → **Commit changes**।
   (লুকানো `.github` ফোল্ডারটিও যেন যায়। না গেলে **Add file → Create new file**-এ নাম লিখুন `.github/workflows/build-apk.yml` আর এই zip-এর ওই ফাইলের লেখা কপি করে বসান।)
3. **Actions** ট্যাবে যান। "Build APK" চলতে শুরু করবে, ৫–১০ মিনিট লাগে।
4. সবুজ টিক এলে রানটিতে ক্লিক করুন → নিচে **Artifacts** থেকে **ULAB-Smart-Library-APK** ডাউনলোড করুন। এর ভেতরে `app-debug.apk`।
5. APK ফোনে পাঠিয়ে ইনস্টল করুন।

## Play Store বা সবার মধ্যে বিতরণের জন্য (signed APK)
**Build → Generate Signed App Bundle / APK → APK** → নতুন keystore তৈরি করুন → **release** বেছে নিন।
keystore ফাইল আর পাসওয়ার্ড নিরাপদে রাখুন। পরের প্রতিটি আপডেট একই keystore দিয়ে সাইন করতে হবে।

## অ্যাপের পেজ হালনাগাদ করতে
লাইব্রেরি অ্যাপের HTML বদলালে নতুন ফাইলটির নাম `index.html` রেখে `app/src/main/assets/`-এ বসান।
তারপর `app/build.gradle`-এ `versionCode` এক বাড়ান (যেমন 1 → 2), আবার Build APK করুন।

## ভয়েস ঠিকমতো চলার জন্য ফোনে যা লাগে
- **Google app** ইনস্টল ও চালু থাকতে হবে (ভয়েস শোনার জন্য)। ইন্টারনেট লাগে।
- **বাংলা কণ্ঠ:** Settings → Text-to-speech output → Speech Services by Google → Install voice data →
  **বাংলা (বাংলাদেশ)** ডাউনলোড করুন। না থাকলে বাংলা লেখা ইংরেজি কণ্ঠে পড়া হয়।
- প্রথমবার মাইক বোতাম চাপলে অ্যাপ মাইক্রোফোনের অনুমতি চাইবে — **Allow** দিন।
- কণ্ঠ বদলাতে: অ্যাপে **More → কণ্ঠ সেটিংস / Voice settings**।

## প্রজেক্টের তথ্য
- Package: `bd.edu.ulab.library` · App name: ULAB Smart Library
- minSdk 24 (Android 7.0 থেকে) · targetSdk 34
- অনুমতি: Internet, Microphone
- কোড: `app/src/main/java/bd/edu/ulab/library/MainActivity.java`
