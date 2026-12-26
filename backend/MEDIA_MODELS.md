# مدل‌های محلی رسانه سازه‌بان

استنتاج ویدئو و صدا روی زیرساخت خود سازه‌بان انجام می‌شود؛ برای inference هیچ کلید API شرکت ثالثی لازم نیست. دریافت اولیه وزن مدل‌ها یک مرحله آماده‌سازی است. پس از نصب، مسیر SDXL/SVD با `local_files_only=True` اجرا می‌شود.

## ساختار مدل‌ها

در `backend/models` این پوشه‌ها را آماده کنید:

- `sdxl/` — مدل کامل SDXL با `model_index.json`
- `stable-video-diffusion/` — مدل کامل SVD با `model_index.json`
- `tts/` — مدل و پیکربندی صدای فارسی Piper
- `storyboard-instruct/` — مدل محلی Qwen2.5-1.5B-Instruct برای طرح‌ریزی صحنه‌ها

Compose پوشه مدل‌ها را فقط‌خواندنی در `/models` به GPU worker متصل می‌کند. فایل‌های حجیم مدل را commit نکنید و داخل APK قرار ندهید.

## گفتار فارسی

از `bash scripts/install_persian_piper_voice.sh` در پوشه backend برای نصب صدای فارسی Piper استفاده کنید. مدل `fa_IR-amir-medium` در مخزن صدای Piper با مجوز MIT منتشر شده است. فایل model card و انتساب سازنده را حفظ کنید.

مقدار `SAZEHBAN_TTS_MODEL_PATH` باید به فایل `/models/tts/fa_IR-amir-medium.onnx` اشاره کند و فایل `.onnx.json` نیز باید کنار آن باشد. اسکریپت نصب، سه صدای فارسی amir، ganji و gyro را آماده می‌کند. با تنظیم `SAZEHBAN_TTS_VOICE_MAP` می‌توان برای گوینده‌های نام‌گذاری‌شده صدای جدا تعیین کرد؛ متن را به شکل `راوی: ...` و `کوروش: ...` در خط‌های جدا بفرستید. منبع: https://huggingface.co/rhasspy/piper-voices

## داستان‌پردازی محلی

با اجرای `bash scripts/install_storyboard_model.sh` مدل Qwen2.5-1.5B-Instruct در پوشه `storyboard-instruct` نصب می‌شود. مسیر `SAZEHBAN_STORY_MODEL_PATH=/models/storyboard-instruct` باید تنظیم شود. برنامه وزن‌ها را فقط از دیسک محلی می‌خواند و در نبود مدل، به طرح‌ریز قطعی ساده بازمی‌گردد. مدل روی CPU بارگذاری می‌شود تا حافظه GPU برای تولید تصویر و ویدئو باقی بماند. مجوز مدل Apache-2.0 است؛ model card را بررسی کنید.

## مدل تصویر و ویدئو

با `bash scripts/install_diffusion_models.sh` وزن‌های SDXL و Stable Video Diffusion در پوشه‌های محلی دریافت می‌شوند. اگر مخزن SVD دسترسی محدود داشته باشد، ابتدا باید شرایط استفاده آن را در حساب میزبان بپذیرید و با `hf auth login` وارد شوید. دریافت وزن‌ها فقط برای آماده‌سازی اولیه است؛ inference بعدی کاملاً محلی و بدون API خارجی انجام می‌شود. مجوز و محدودیت‌های استفاده تجاری هر دو مدل را پیش از استقرار بررسی کنید. هر دو مدل باید کامل باشند؛ وجود پوشه خالی کافی نیست. API تا زمان وجود فایل‌های واقعی مدل، وابستگی‌های اجرایی و CUDA فعال، وضعیت موتور را `not_ready` اعلام می‌کند.

## سخت‌افزار و اجرا

- GPU انویدیا با CUDA سازگار و حافظه کافی برای SDXL و SVD
- Docker و NVIDIA Container Toolkit
- فضای ذخیره‌سازی پایدار برای وزن مدل‌ها و فایل‌های MP4

اجرا: `docker compose --profile gpu up --build -d` سپس بررسی کامل: `docker compose --profile gpu exec media-worker bash scripts/verify_media_stack.sh`

اگر GPU یا مدل‌های تصویر/ویدئو نصب نباشند، تولید انجام نمی‌شود و job به‌صورت خطای قابل پیگیری خاتمه می‌یابد. اگر متن گویندگی درخواست شود ولی مدل Piper آماده نباشد، سیستم موفقیت جعلی اعلام نمی‌کند.


## نصب مستقل موتور تصویر

برای فعال‌کردن فقط تولید تصویر، بدون دانلود مدل ویدئو، از اسکریپت مستقل زیر استفاده کنید:

`bash scripts/install_image_model.sh`

سپس متغیر `SAZEHBAN_IMAGE_MODEL_PATH=/models/sdxl` را تنظیم و بررسی ساختاری/وزن‌ها را اجرا کنید:

`bash scripts/verify_image_stack.sh`

این بررسی وجود وزن‌های واقعی اجزای اصلی SDXL، وابستگی Diffusers و CUDA را کنترل می‌کند؛ با این حال، «آماده‌بودن ساختاری» جای آزمون inference واقعی روی GPU را نمی‌گیرد. پذیرش نهایی تصویر نیازمند اجرای یک job آزمایشی و بررسی PNG و SHA-256 آن است.
