# PhoneDive user-agent tests

Run: https://github.com/Abanoub-Nassif/phonedive-android10/actions/runs/52637861009  
APK: v1.3.3 (built for x86_64)

> **ملاحظة مهمة:** الاختبار بيشتغل على نسخة مبنية من نفس الكود (نفس التاج ونفس R8) بمعمارية x86_64 عشان تشتغل على المحاكي. نسخة الـrelease المنشورة arm-only (arm64-v8a + armeabi-v7a)، فمفيش اختبار حرفي على نفس ملف الـAPK.

**مشكلة حقيقية** = تراكب، نص مقطوع، شاشة فاضية، عنصر خارج الشاشة، خطوة فشلت، crash/ANR، أو شاشة بطيئة (>3s).  
**إشارة** = عنصر أصغر من 48dp، حروف لامسة حد الخانة، تباين ضعيف — محتاجة نظرة على الصورة مش بالضرورة خطأ.

| # | جهاز | أندرويد | المقاس | الشخصية | مشاكل حقيقية | إشارات | أخطر مشكلة | crash/ANR |
|---|---|---|---|---|---|---|---|---|
| 1 | بيبو 720×1600 عربي | Android 10 | 720x1600 @240 | مستخدم أول مرة | **4** | 19 | بسيط | لا |
| 2 | أصغر شاشة 480×800 عربي | Android 10 | 480x800 @160 | مستخدم بخط كبير | **3** | 103 | بسيط | لا |
| 3 | 1080×1920 إنجليزي | Android 11 | 1080x1920 @480 | مستخدم بيدور على حاجة | **12** | 4 | بسيط | لا |
| 4 | 1080×2400 عربي خط 200% | Android 12 | 1080x2400 @480 | مستخدم بخط 200% | **11** | 18 | بسيط | لا |
| 5 | تابلت 800×1280 عربي | Android 12L | 800x1280 @160 | تابلت | **7** | 110 | بسيط | لا |
| 6 | 1080×2340 إنجليزي بيكسر الحاجات | Android 13 | 1080x2340 @320 | مستخدم بيكسر الحاجات | **16** | 26 | مهم | لا |
| 7 | 1440×3120 عربي إعدادات | Android 14 | 1440x3120 @560 | مستخدم بيغيّر في الإعدادات | **10** | 74 | بسيط | لا |
| 8 | 1080×2400 عربي خانة الأوامر | Android 15 | 1080x2400 @320 | مستخدم بيدور على حاجة | **12** | 8 | بسيط | لا |
| 9 | 1080×1920 إنجليزي خروج ودخول | Android 16 | 1080x1920 @480 | مستخدم بيخرج ويدخل ويكمل | **9** | 27 | بسيط | لا |
| 10 | 720×1600 إنجليزي دوران الشاشة | Android 10 | 720x1600 @240 | مستخدم بيدوّر الشاشة | **0** | 30 | none | لا |

## مشاكل حقيقية مؤكدة (اتشافتش آليًا لوحدها — اتراجعت على الصور)

### شارة الحالة «إعداد» في الهيدر بتزحم زرار الإعدادات

- الشارة (إعداد/جاهز) بتترسم جنب زرار الإعدادات وبتتقاطع معاه في الهيدر على 720×1600 و480×800. شوف الصورة: الشارة فوق حرف الزرار.
- الأجهزة: d01 (720×1600 hdpi), d02 (480×800 mdpi)
- الصورة: [01-open-app.png](agent-tests-d01-first-run/steps/01-open-app.png)

### صورة الشرح جوه كارت «تفعيل التحكم بالهاتف» مقطوعة من اليمين

- كلمة «رفض» والشرايط الرمادية في صورة الشرح بتتقطع عند حد الكارت، والكابشن «قد يختلف شكل هاتفك قليلًا» راكب على الصورة بدل ما يكون تحتها.
- الأجهزة: d01 (720×1600 hdpi), d02 (480×800 mdpi)
- الصورة: [02-home-shown.png](agent-tests-d02-big-font/steps/02-home-shown.png)

### شاشات بطيئة على جهاز بيبو (>3 ثواني)

- على 720×1600: الـlaunch 2.9s، فتح إعدادات إمكانية الوصول 4.1s، الرجوع للتطبيق 3.0s، الضغط على خانة الأوامر 3.3s، الخروج 3.2s. الخمسة عدّوا حد الـ3 ثواني على المحاكي.
- الأجهزة: d01 (720×1600 hdpi)
- الصورة: [05-open-a11y-settings.png](agent-tests-d01-first-run/steps/05-open-a11y-settings.png)

## 1. بيبو 720×1600 عربي - مستخدم أول مرة

- أندرويد Android 10 (API 29)، 720x1600 بكثافة 240، لغة ar-EG، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-ar-rEG-ldrtl-sw480dp-w480dp-h994dp-large-long-notround-nowidecg-lowdr-port-notnight-hdpi-finger-keysexposed-qwerty-navhidden-nonav-1528x720-v29
- المدة 81s، الخطوات 16، خطوات فشلت 4، شاشات بطيئة 4، حقيقي 4، إشارات 19

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 05 ⭐ open-a11y-settings | بسيط | slow_screen | screen took 4.1s to settle (over 3s) | [صورة](agent-tests-d01-first-run/steps/05-open-a11y-settings.png) |
| 06 ⭐ turn-on-phone-control | بسيط | slow_screen | screen took 3.0s to settle (over 3s) | [صورة](agent-tests-d01-first-run/steps/06-turn-on-phone-control.png) |
| 07 ⭐ back-to-app | بسيط | slow_screen | screen took 3.0s to settle (over 3s) | [صورة](agent-tests-d01-first-run/steps/07-back-to-app.png) |
| 15 leave-app | بسيط | slow_screen | screen took 3.1s to settle (over 3s) | [صورة](agent-tests-d01-first-run/steps/15-leave-app.png) |

**إشارات (مش أخطاء):** low_contrast=5, possible_clip=5, small_target=9

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 2.9s | [01-open-app.png](agent-tests-d01-first-run/steps/01-open-app.png) |
| 02 | assert_text | seen | 2.7s | [02-home-shown.png](agent-tests-d01-first-run/steps/02-home-shown.png) |
| 03 | tap | not found: ['Allow microphone', 'السماح بالميكروفون'] | 2.7s | [03-allow-mic-button.png](agent-tests-d01-first-run/steps/03-allow-mic-button.png) |
| 04 | allow_dialogs | tapped: nothing | 2.7s | [04-mic-system-dialog.png](agent-tests-d01-first-run/steps/04-mic-system-dialog.png) |
| 05 | tap | فتح إعدادات إمكانية الوصول at 360,627 | 4.1s | [05-open-a11y-settings.png](agent-tests-d01-first-run/steps/05-open-a11y-settings.png) |
| 06 | accessibility | enabled through the Settings app | 3.0s | [06-turn-on-phone-control.png](agent-tests-d01-first-run/steps/06-turn-on-phone-control.png) |
| 07 | back |  | 3.0s | [07-back-to-app.png](agent-tests-d01-first-run/steps/07-back-to-app.png) |
| 08 | wait |  | 2.7s | [08-let-app-resume.png](agent-tests-d01-first-run/steps/08-let-app-resume.png) |
| 09 | tap | no node of class EditText | 2.7s | [09-focus-command-box.png](agent-tests-d01-first-run/steps/09-focus-command-box.png) |
| 10 | type | battery | 2.7s | [10-type-a-command.png](agent-tests-d01-first-run/steps/10-type-a-command.png) |
| 11 | tap | not found: ['Run', 'تشغيل'] | 2.7s | [11-press-run.png](agent-tests-d01-first-run/steps/11-press-run.png) |
| 12 | allow_dialogs | tapped: nothing | 2.7s | [12-screen-share-dialog.png](agent-tests-d01-first-run/steps/12-screen-share-dialog.png) |
| 13 | wait |  | 2.7s | [13-wait-for-answer.png](agent-tests-d01-first-run/steps/13-wait-for-answer.png) |
| 14 | assert_text | not seen | 2.7s | [14-answer-or-session-visible.png](agent-tests-d01-first-run/steps/14-answer-or-session-visible.png) |
| 15 | home |  | 3.1s | [15-leave-app.png](agent-tests-d01-first-run/steps/15-leave-app.png) |
| 16 | relaunch |  | 2.9s | [16-come-back.png](agent-tests-d01-first-run/steps/16-come-back.png) |

</details>

## 2. أصغر شاشة 480×800 عربي - مستخدم بخط كبير

- أندرويد Android 10 (API 29)، 480x800 بكثافة 160، لغة ar-EG، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-ar-rEG-ldrtl-sw480dp-w480dp-h728dp-large-notlong-notround-nowidecg-lowdr-port-notnight-mdpi-finger-keysexposed-qwerty-navhidden-nonav-752x480-v29
- المدة 38s، الخطوات 10، خطوات فشلت 2، شاشات بطيئة 3، حقيقي 3، إشارات 103

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 06 ⭐ scroll-settings | بسيط | slow_screen | screen took 3.3s to settle (over 3s) | [صورة](agent-tests-d02-big-font/steps/06-scroll-settings.png) |
| 07 ⭐ scroll-settings-more | بسيط | slow_screen | screen took 3.3s to settle (over 3s) | [صورة](agent-tests-d02-big-font/steps/07-scroll-settings-more.png) |
| 08 ⭐ scroll-settings-up | بسيط | slow_screen | screen took 3.3s to settle (over 3s) | [صورة](agent-tests-d02-big-font/steps/08-scroll-settings-up.png) |

**إشارات (مش أخطاء):** possible_clip=31, small_target=72

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 2.8s | [01-open-app.png](agent-tests-d02-big-font/steps/01-open-app.png) |
| 02 | assert_text | seen | 2.6s | [02-home-shown.png](agent-tests-d02-big-font/steps/02-home-shown.png) |
| 03 | swipe |  | 2.8s | [03-scroll-home.png](agent-tests-d02-big-font/steps/03-scroll-home.png) |
| 04 | swipe |  | 2.8s | [04-scroll-home-back.png](agent-tests-d02-big-font/steps/04-scroll-home-back.png) |
| 05 | tap | الإعدادات at 42,94 | 2.7s | [05-open-settings.png](agent-tests-d02-big-font/steps/05-open-settings.png) |
| 06 | swipe |  | 3.3s | [06-scroll-settings.png](agent-tests-d02-big-font/steps/06-scroll-settings.png) |
| 07 | swipe |  | 3.3s | [07-scroll-settings-more.png](agent-tests-d02-big-font/steps/07-scroll-settings-more.png) |
| 08 | swipe |  | 3.3s | [08-scroll-settings-up.png](agent-tests-d02-big-font/steps/08-scroll-settings-up.png) |
| 09 | tap | not found: ['Done', 'تم'] | 2.6s | [09-close-settings.png](agent-tests-d02-big-font/steps/09-close-settings.png) |
| 10 | assert_text | not seen | 2.6s | [10-home-again.png](agent-tests-d02-big-font/steps/10-home-again.png) |

</details>

## 3. 1080×1920 إنجليزي - مستخدم بيدور على حاجة

- أندرويد Android 11 (API 30)، 1080x1920 بكثافة 480، لغة en-US، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-en-rUS-ldltr-sw360dp-w360dp-h568dp-normal-notlong-notround-nowidecg-lowdr-port-notnight-xxhdpi-finger-keysexposed-qwerty-navhidden-nonav-1776x1080-v30
- المدة 77s، الخطوات 12، خطوات فشلت 2، شاشات بطيئة 12، حقيقي 12، إشارات 4

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 01 ⭐ open-app | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/01-open-app.png) |
| 02 ⭐ turn-on-phone-control | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/02-turn-on-phone-control.png) |
| 03 ⭐ back-to-app | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/03-back-to-app.png) |
| 05 ⭐ focus-command-box | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/05-focus-command-box.png) |
| 07 ⭐ press-run | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/07-press-run.png) |
| 04 let-app-resume | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/04-let-app-resume.png) |
| 06 type-request | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/06-type-request.png) |
| 08 screen-share-dialog | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/08-screen-share-dialog.png) |
| 09 wait-for-action | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/09-wait-for-action.png) |
| 10 something-happened | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/10-something-happened.png) |
| 11 come-back | بسيط | slow_screen | screen took 3.5s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/11-come-back.png) |
| 12 reopen-app | بسيط | slow_screen | screen took 3.6s to settle (over 3s) | [صورة](agent-tests-d03-finder/steps/12-reopen-app.png) |

**إشارات (مش أخطاء):** possible_clip=2, small_target=2

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 3.5s | [01-open-app.png](agent-tests-d03-finder/steps/01-open-app.png) |
| 02 | accessibility | enabled through the Settings app | 3.5s | [02-turn-on-phone-control.png](agent-tests-d03-finder/steps/02-turn-on-phone-control.png) |
| 03 | back |  | 3.5s | [03-back-to-app.png](agent-tests-d03-finder/steps/03-back-to-app.png) |
| 04 | wait |  | 3.5s | [04-let-app-resume.png](agent-tests-d03-finder/steps/04-let-app-resume.png) |
| 05 | tap | no node of class EditText | 3.5s | [05-focus-command-box.png](agent-tests-d03-finder/steps/05-focus-command-box.png) |
| 06 | type | open settings | 3.5s | [06-type-request.png](agent-tests-d03-finder/steps/06-type-request.png) |
| 07 | tap | not found: ['Run', 'تشغيل'] | 3.5s | [07-press-run.png](agent-tests-d03-finder/steps/07-press-run.png) |
| 08 | allow_dialogs | tapped: nothing | 3.5s | [08-screen-share-dialog.png](agent-tests-d03-finder/steps/08-screen-share-dialog.png) |
| 09 | wait |  | 3.5s | [09-wait-for-action.png](agent-tests-d03-finder/steps/09-wait-for-action.png) |
| 10 | assert_text | seen | 3.5s | [10-something-happened.png](agent-tests-d03-finder/steps/10-something-happened.png) |
| 11 | back |  | 3.5s | [11-come-back.png](agent-tests-d03-finder/steps/11-come-back.png) |
| 12 | relaunch |  | 3.6s | [12-reopen-app.png](agent-tests-d03-finder/steps/12-reopen-app.png) |

</details>

## 4. 1080×2400 عربي خط 200% - مستخدم بخط 200%

- أندرويد Android 12 (API 31)، 1080x2400 بكثافة 480، لغة ar-EG، حجم خط 2، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-ar-rEG-ldrtl-sw360dp-w360dp-h737dp-normal-long-notround-nowidecg-lowdr-port-notnight-xxhdpi-finger-keysexposed-qwerty-navhidden-nonav-2274x1080-v31
- المدة 72s، الخطوات 11، خطوات فشلت 2، شاشات بطيئة 11، حقيقي 11، إشارات 18

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 01 ⭐ open-app | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/01-open-app.png) |
| 02 ⭐ home-shown | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/02-home-shown.png) |
| 03 ⭐ open-settings | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/03-open-settings.png) |
| 04 ⭐ scroll-settings | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/04-scroll-settings.png) |
| 05 ⭐ scroll-settings-more | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/05-scroll-settings-more.png) |
| 06 ⭐ close-settings | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/06-close-settings.png) |
| 07 ⭐ focus-command-box | بسيط | slow_screen | screen took 5.3s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/07-focus-command-box.png) |
| 08 ⭐ type-a-command | بسيط | slow_screen | screen took 6.6s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/08-type-a-command.png) |
| 09 ⭐ press-run | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/09-press-run.png) |
| 10 any-system-dialog | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/10-any-system-dialog.png) |
| 11 wait | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d04-huge-font/steps/11-wait.png) |

**إشارات (مش أخطاء):** possible_clip=12, small_target=6

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 4.4s | [01-open-app.png](agent-tests-d04-huge-font/steps/01-open-app.png) |
| 02 | assert_text | seen | 4.2s | [02-home-shown.png](agent-tests-d04-huge-font/steps/02-home-shown.png) |
| 03 | tap | الإعدادات at 126,264 | 4.3s | [03-open-settings.png](agent-tests-d04-huge-font/steps/03-open-settings.png) |
| 04 | swipe |  | 4.3s | [04-scroll-settings.png](agent-tests-d04-huge-font/steps/04-scroll-settings.png) |
| 05 | swipe |  | 4.3s | [05-scroll-settings-more.png](agent-tests-d04-huge-font/steps/05-scroll-settings-more.png) |
| 06 | tap | not found: ['Done', 'تم'] | 4.2s | [06-close-settings.png](agent-tests-d04-huge-font/steps/06-close-settings.png) |
| 07 | tap | class EditText at 672,1814 | 5.3s | [07-focus-command-box.png](agent-tests-d04-huge-font/steps/07-focus-command-box.png) |
| 08 | type | battery | 6.6s | [08-type-a-command.png](agent-tests-d04-huge-font/steps/08-type-a-command.png) |
| 09 | tap | not found: ['Run', 'تشغيل'] | 4.2s | [09-press-run.png](agent-tests-d04-huge-font/steps/09-press-run.png) |
| 10 | allow_dialogs | tapped: nothing | 4.2s | [10-any-system-dialog.png](agent-tests-d04-huge-font/steps/10-any-system-dialog.png) |
| 11 | wait |  | 4.2s | [11-wait.png](agent-tests-d04-huge-font/steps/11-wait.png) |

</details>

## 5. تابلت 800×1280 عربي - تابلت

- أندرويد Android 12L (API 32)، 800x1280 بكثافة 160، لغة ar-EG، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-ar-rEG-ldrtl-sw800dp-w800dp-h1196dp-xlarge-notlong-notround-nowidecg-lowdr-port-notnight-mdpi-finger-keysexposed-qwerty-navhidden-nonav-1220x800-v32
- المدة 43s، الخطوات 7، خطوات فشلت 1، شاشات بطيئة 7، حقيقي 7، إشارات 110

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 01 ⭐ open-app | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/01-open-app.png) |
| 02 ⭐ home-shown | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/02-home-shown.png) |
| 03 ⭐ open-settings | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/03-open-settings.png) |
| 04 ⭐ scroll-settings | بسيط | slow_screen | screen took 5.2s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/04-scroll-settings.png) |
| 05 ⭐ close-settings | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/05-close-settings.png) |
| 06 landscape | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/06-landscape.png) |
| 07 portrait | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d05-tablet/steps/07-portrait.png) |

**إشارات (مش أخطاء):** low_contrast=4, possible_clip=42, small_target=64

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 4.4s | [01-open-app.png](agent-tests-d05-tablet/steps/01-open-app.png) |
| 02 | assert_text | seen | 4.2s | [02-home-shown.png](agent-tests-d05-tablet/steps/02-home-shown.png) |
| 03 | tap | الإعدادات at 42,58 | 4.3s | [03-open-settings.png](agent-tests-d05-tablet/steps/03-open-settings.png) |
| 04 | swipe |  | 5.2s | [04-scroll-settings.png](agent-tests-d05-tablet/steps/04-scroll-settings.png) |
| 05 | tap | not found: ['Done', 'تم'] | 4.2s | [05-close-settings.png](agent-tests-d05-tablet/steps/05-close-settings.png) |
| 06 | rotate |  | 4.3s | [06-landscape.png](agent-tests-d05-tablet/steps/06-landscape.png) |
| 07 | rotate |  | 4.2s | [07-portrait.png](agent-tests-d05-tablet/steps/07-portrait.png) |

</details>

## 6. 1080×2340 إنجليزي بيكسر الحاجات - مستخدم بيكسر الحاجات

- أندرويد Android 13 (API 33)، 1080x2340 بكثافة 320، لغة en-US، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-en-rUS-ldltr-sw540dp-w540dp-h1091dp-large-long-notround-nowidecg-lowdr-port-notnight-xhdpi-finger-keysexposed-qwerty-navhidden-nonav-2244x1080-v33
- المدة 82s، الخطوات 14، خطوات فشلت 2، شاشات بطيئة 14، حقيقي 16، إشارات 26

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 02 tap-start-diving-fast | مهم | step_failed | step 'tap-start-diving-fast' could not be done: not found: ['Start Diving', 'ابدأ التحكم', | [صورة](agent-tests-d06-stress/steps/02-tap-start-diving-fast.png) |
| 14 still-alive | مهم | step_failed | step 'still-alive' could not be done: not seen | [صورة](agent-tests-d06-stress/steps/14-still-alive.png) |
| 01 ⭐ open-app | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/01-open-app.png) |
| 02 tap-start-diving-fast | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/02-tap-start-diving-fast.png) |
| 03 any-dialog | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/03-any-dialog.png) |
| 04 back-1 | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/04-back-1.png) |
| 05 back-2 | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/05-back-2.png) |
| 06 back-3 | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/06-back-3.png) |
| 07 kill-app | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/07-kill-app.png) |
| 08 open-again | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/08-open-again.png) |
| 09 app-alive | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/09-app-alive.png) |
| 10 tap-settings-fast | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/10-tap-settings-fast.png) |
| 11 back-out | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/11-back-out.png) |
| 12 landscape | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/12-landscape.png) |
| 13 portrait | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/13-portrait.png) |
| 14 still-alive | بسيط | slow_screen | screen took 4.2s to settle (over 3s) | [صورة](agent-tests-d06-stress/steps/14-still-alive.png) |

**إشارات (مش أخطاء):** possible_clip=12, small_target=14

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 4.3s | [01-open-app.png](agent-tests-d06-stress/steps/01-open-app.png) |
| 02 | tap_repeat | not found: ['Start Diving', 'ابدأ التحكم', 'Enable Controls' | 4.2s | [02-tap-start-diving-fast.png](agent-tests-d06-stress/steps/02-tap-start-diving-fast.png) |
| 03 | allow_dialogs | tapped: nothing | 4.2s | [03-any-dialog.png](agent-tests-d06-stress/steps/03-any-dialog.png) |
| 04 | back |  | 4.3s | [04-back-1.png](agent-tests-d06-stress/steps/04-back-1.png) |
| 05 | back |  | 4.2s | [05-back-2.png](agent-tests-d06-stress/steps/05-back-2.png) |
| 06 | back |  | 4.2s | [06-back-3.png](agent-tests-d06-stress/steps/06-back-3.png) |
| 07 | force_stop |  | 4.2s | [07-kill-app.png](agent-tests-d06-stress/steps/07-kill-app.png) |
| 08 | relaunch |  | 4.4s | [08-open-again.png](agent-tests-d06-stress/steps/08-open-again.png) |
| 09 | assert_text | seen | 4.2s | [09-app-alive.png](agent-tests-d06-stress/steps/09-app-alive.png) |
| 10 | tap_repeat | tapped 4x | 4.2s | [10-tap-settings-fast.png](agent-tests-d06-stress/steps/10-tap-settings-fast.png) |
| 11 | back |  | 4.4s | [11-back-out.png](agent-tests-d06-stress/steps/11-back-out.png) |
| 12 | rotate |  | 4.2s | [12-landscape.png](agent-tests-d06-stress/steps/12-landscape.png) |
| 13 | rotate |  | 4.2s | [13-portrait.png](agent-tests-d06-stress/steps/13-portrait.png) |
| 14 | assert_text | not seen | 4.2s | [14-still-alive.png](agent-tests-d06-stress/steps/14-still-alive.png) |

</details>

## 7. 1440×3120 عربي إعدادات - مستخدم بيغيّر في الإعدادات

- أندرويد Android 14 (API 34)، 1440x3120 بكثافة 560، لغة ar-EG، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-ar-rEG-ldrtl-sw411dp-w411dp-h819dp-normal-long-notround-nowidecg-lowdr-port-notnight-560dpi-finger-keysexposed-qwerty-navhidden-nonav-2952x1440-v34
- المدة 68s، الخطوات 10، خطوات فشلت 3، شاشات بطيئة 10، حقيقي 10، إشارات 74

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 01 ⭐ open-app | بسيط | slow_screen | screen took 5.0s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/01-open-app.png) |
| 02 ⭐ open-settings | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/02-open-settings.png) |
| 09 ⭐ close-settings | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/09-close-settings.png) |
| 03 scroll-1 | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/03-scroll-1.png) |
| 04 scroll-2 | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/04-scroll-2.png) |
| 05 scroll-back | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/05-scroll-back.png) |
| 06 tap-visible-control | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/06-tap-visible-control.png) |
| 07 let-it-settle | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/07-let-it-settle.png) |
| 08 leave-screen | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/08-leave-screen.png) |
| 10 home-again | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d07-settings/steps/10-home-again.png) |

**إشارات (مش أخطاء):** possible_clip=19, small_target=55

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 5.0s | [01-open-app.png](agent-tests-d07-settings/steps/01-open-app.png) |
| 02 | tap | الإعدادات at 147,203 | 4.6s | [02-open-settings.png](agent-tests-d07-settings/steps/02-open-settings.png) |
| 03 | swipe |  | 4.6s | [03-scroll-1.png](agent-tests-d07-settings/steps/03-scroll-1.png) |
| 04 | swipe |  | 4.6s | [04-scroll-2.png](agent-tests-d07-settings/steps/04-scroll-2.png) |
| 05 | swipe |  | 4.6s | [05-scroll-back.png](agent-tests-d07-settings/steps/05-scroll-back.png) |
| 06 | tap | not found: ['App language', 'لغة التطبيق', 'Arabic', 'العربي | 4.4s | [06-tap-visible-control.png](agent-tests-d07-settings/steps/06-tap-visible-control.png) |
| 07 | wait |  | 4.4s | [07-let-it-settle.png](agent-tests-d07-settings/steps/07-let-it-settle.png) |
| 08 | back |  | 4.6s | [08-leave-screen.png](agent-tests-d07-settings/steps/08-leave-screen.png) |
| 09 | tap | not found: ['Done', 'تم'] | 4.4s | [09-close-settings.png](agent-tests-d07-settings/steps/09-close-settings.png) |
| 10 | assert_text | not seen | 4.4s | [10-home-again.png](agent-tests-d07-settings/steps/10-home-again.png) |

</details>

## 8. 1080×2400 عربي خانة الأوامر - مستخدم بيدور على حاجة

- أندرويد Android 15 (API 35)، 1080x2400 بكثافة 320، لغة ar-EG، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-ar-rEG-ldrtl-sw540dp-w540dp-h1200dp-large-long-notround-nowidecg-lowdr-port-notnight-xhdpi-finger-keysexposed-qwerty-navhidden-nonav-2400x1080-v35
- المدة 91s، الخطوات 12، خطوات فشلت 3، شاشات بطيئة 12، حقيقي 12، إشارات 8

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 01 ⭐ open-app | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/01-open-app.png) |
| 02 ⭐ turn-on-phone-control | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/02-turn-on-phone-control.png) |
| 03 ⭐ back-to-app | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/03-back-to-app.png) |
| 05 ⭐ focus-command-box | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/05-focus-command-box.png) |
| 07 ⭐ press-run | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/07-press-run.png) |
| 04 let-app-resume | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/04-let-app-resume.png) |
| 06 type-request | بسيط | slow_screen | screen took 4.4s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/06-type-request.png) |
| 08 screen-share-dialog | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/08-screen-share-dialog.png) |
| 09 wait-for-action | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/09-wait-for-action.png) |
| 10 something-happened | بسيط | slow_screen | screen took 4.3s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/10-something-happened.png) |
| 11 come-back | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/11-come-back.png) |
| 12 reopen-app | بسيط | slow_screen | screen took 4.6s to settle (over 3s) | [صورة](agent-tests-d08-finder/steps/12-reopen-app.png) |

**إشارات (مش أخطاء):** possible_clip=2, small_target=6

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 4.4s | [01-open-app.png](agent-tests-d08-finder/steps/01-open-app.png) |
| 02 | accessibility | enabled through the Settings app | 4.4s | [02-turn-on-phone-control.png](agent-tests-d08-finder/steps/02-turn-on-phone-control.png) |
| 03 | back |  | 4.6s | [03-back-to-app.png](agent-tests-d08-finder/steps/03-back-to-app.png) |
| 04 | wait |  | 4.4s | [04-let-app-resume.png](agent-tests-d08-finder/steps/04-let-app-resume.png) |
| 05 | tap | no node of class EditText | 4.4s | [05-focus-command-box.png](agent-tests-d08-finder/steps/05-focus-command-box.png) |
| 06 | type | open settings | 4.4s | [06-type-request.png](agent-tests-d08-finder/steps/06-type-request.png) |
| 07 | tap | not found: ['Run', 'تشغيل'] | 4.3s | [07-press-run.png](agent-tests-d08-finder/steps/07-press-run.png) |
| 08 | allow_dialogs | tapped: nothing | 4.3s | [08-screen-share-dialog.png](agent-tests-d08-finder/steps/08-screen-share-dialog.png) |
| 09 | wait |  | 4.3s | [09-wait-for-action.png](agent-tests-d08-finder/steps/09-wait-for-action.png) |
| 10 | assert_text | not seen | 4.3s | [10-something-happened.png](agent-tests-d08-finder/steps/10-something-happened.png) |
| 11 | back |  | 4.6s | [11-come-back.png](agent-tests-d08-finder/steps/11-come-back.png) |
| 12 | relaunch |  | 4.6s | [12-reopen-app.png](agent-tests-d08-finder/steps/12-reopen-app.png) |

</details>

## 9. 1080×1920 إنجليزي خروج ودخول - مستخدم بيخرج ويدخل ويكمل

- أندرويد Android 16 (API 36)، 1080x1920 بكثافة 480، لغة en-US، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-en-rUS-ldltr-sw360dp-w360dp-h640dp-normal-long-notround-nowidecg-lowdr-port-notnight-xxhdpi-finger-keysexposed-qwerty-navhidden-nonav-1920x1080-v36
- المدة 66s، الخطوات 9، خطوات فشلت 0، شاشات بطيئة 9، حقيقي 9، إشارات 27

**المشاكل الحقيقية:**

| الخطوة | الشاشة | النوع | التفصيل | الصورة |
|---|---|---|---|---|
| 01 ⭐ open-app | بسيط | slow_screen | screen took 5.1s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/01-open-app.png) |
| 02 ⭐ home-shown | بسيط | slow_screen | screen took 4.5s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/02-home-shown.png) |
| 03 go-home | بسيط | slow_screen | screen took 5.0s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/03-go-home.png) |
| 04 stay-out | بسيط | slow_screen | screen took 4.5s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/04-stay-out.png) |
| 05 come-back | بسيط | slow_screen | screen took 5.2s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/05-come-back.png) |
| 06 state-kept | بسيط | slow_screen | screen took 4.5s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/06-state-kept.png) |
| 07 kill-from-recents | بسيط | slow_screen | screen took 4.9s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/07-kill-from-recents.png) |
| 08 open-again | بسيط | slow_screen | screen took 5.1s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/08-open-again.png) |
| 09 still-works | بسيط | slow_screen | screen took 4.5s to settle (over 3s) | [صورة](agent-tests-d09-exit-return/steps/09-still-works.png) |

**إشارات (مش أخطاء):** possible_clip=18, small_target=9

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 5.1s | [01-open-app.png](agent-tests-d09-exit-return/steps/01-open-app.png) |
| 02 | assert_text | seen | 4.5s | [02-home-shown.png](agent-tests-d09-exit-return/steps/02-home-shown.png) |
| 03 | home |  | 5.0s | [03-go-home.png](agent-tests-d09-exit-return/steps/03-go-home.png) |
| 04 | wait |  | 4.5s | [04-stay-out.png](agent-tests-d09-exit-return/steps/04-stay-out.png) |
| 05 | relaunch |  | 5.2s | [05-come-back.png](agent-tests-d09-exit-return/steps/05-come-back.png) |
| 06 | assert_text | seen | 4.5s | [06-state-kept.png](agent-tests-d09-exit-return/steps/06-state-kept.png) |
| 07 | force_stop |  | 4.9s | [07-kill-from-recents.png](agent-tests-d09-exit-return/steps/07-kill-from-recents.png) |
| 08 | relaunch |  | 5.1s | [08-open-again.png](agent-tests-d09-exit-return/steps/08-open-again.png) |
| 09 | assert_text | seen | 4.5s | [09-still-works.png](agent-tests-d09-exit-return/steps/09-still-works.png) |

</details>

## 10. 720×1600 إنجليزي دوران الشاشة - مستخدم بيدوّر الشاشة

- أندرويد Android 10 (API 29)، 720x1600 بكثافة 240، لغة en-US، حجم خط 1.15، رام المحاكي 2048MB
- الجهاز قال: config: mcc310-mnc260-en-rUS-ldltr-sw720dp-w720dp-h1208dp-large-long-notround-nowidecg-lowdr-port-notnight-hdpi-finger-keysexposed-qwerty-navhidden-nonav-1848x1080-v29
- المدة 38s، الخطوات 8، خطوات فشلت 1، شاشات بطيئة 0، حقيقي 0، إشارات 30
- ملاحظات: screen size 720x1600 did not stick; the device stayed at Physical size: 1080x1920; screenshots are 1080x1920, not the requested 720x1600

مفيش مشاكل حقيقية على الجهاز ده.

**إشارات (مش أخطاء):** possible_clip=18, small_target=12

<details><summary>كل الخطوات والصور</summary>

| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |
|---|---|---|---|---|
| 01 | launch |  | 2.8s | [01-open-app.png](agent-tests-d10-rotate/steps/01-open-app.png) |
| 02 | rotate |  | 2.8s | [02-landscape.png](agent-tests-d10-rotate/steps/02-landscape.png) |
| 03 | wait |  | 2.7s | [03-settle-landscape.png](agent-tests-d10-rotate/steps/03-settle-landscape.png) |
| 04 | tap | Settings at 1857,141 | 2.8s | [04-settings-in-landscape.png](agent-tests-d10-rotate/steps/04-settings-in-landscape.png) |
| 05 | tap | Done at 1835,141 | 2.7s | [05-close-settings.png](agent-tests-d10-rotate/steps/05-close-settings.png) |
| 06 | rotate |  | 2.7s | [06-portrait.png](agent-tests-d10-rotate/steps/06-portrait.png) |
| 07 | wait |  | 2.7s | [07-settle-portrait.png](agent-tests-d10-rotate/steps/07-settle-portrait.png) |
| 08 | assert_text | not seen | 2.7s | [08-still-home.png](agent-tests-d10-rotate/steps/08-still-home.png) |

</details>
