package com.acestep.mobile;

import android.content.Context;
import java.util.LinkedHashMap;
import java.util.Map;

final class UiText {
    private static final Map<String, String> EN = new LinkedHashMap<>();
    static boolean english(Context c) {
        return c.getSharedPreferences("ui", 0).getString("language", "en").equals("en");
    }
    static String pick(Context c, String ru, String en) { return english(c) ? en : ru; }
    static {
        String[][] entries = {
            {"Твоя музыка.\nТвои правила.", "Your music.\nYour rules."},
            {"Локальная студия на базе ACE-Step", "An offline studio powered by ACE-Step"},
            {"◉  ДВИЖОК И МОДЕЛИ", "◉  ENGINE & MODELS"},
            {"Выбрать модели из каталога", "Choose models from catalog"},
            {"↓  Скачать выбранные модели", "↓  Download selected models"},
            {"Импортировать GGUF", "Import GGUF"},
            {"Доступ к /sdcard/PortableStudioAI", "Storage access: /sdcard/PortableStudioAI"},
            {"CPU · Держите приложение открытым во время загрузки и генерации.", "Keep the app open while downloading or generating."},
            {"Создать трек", "Create a song"},
            {"Опиши звук, который хочешь услышать", "Describe the sound you want to hear"},
            {"ОПИСАНИЕ", "DESCRIPTION"},
            {"Например: атмосферный synthwave, тёплые синтезаторы, ночной город", "For example: atmospheric synthwave, warm synths, a city at night"},
            {"Инструментал", "Instrumental"},
            {"ТЕКСТ ПЕСНИ", "LYRICS"},
            {"Твой текст...", "Your lyrics..."},
            {"ДЛИТЕЛЬНОСТЬ", "DURATION"}, {" СЕК", " SEC"},
            {"ПОТОКИ CPU", "CPU THREADS"},
            {"Авто (половина доступных потоков)", "Auto (half the available threads)"},
            {" потоков", " threads"},
            {"ВЫЧИСЛИТЕЛЬНЫЙ БЭКЕНД", "COMPUTE BACKEND"},
            {"экспериментально", "experimental"},
            {"Vulkan: уменьшенные GPU-пакеты. Длинные треки могут вызвать сильные торможения и нагрев. OpenCL пока недоступен.", "Vulkan uses smaller GPU submissions. Long songs may cause severe slowdowns and heat. OpenCL is not available."},
            {"ЭКСПЕРИМЕНТАЛЬНЫЕ НАСТРОЙКИ VULKAN", "EXPERIMENTAL VULKAN SETTINGS"},
            {"Меняйте по одному параметру. Возможны зависания телефона, ошибки драйвера и испорченный звук. Драйвер может запоминать настройки до перезапуска приложения.", "Change one setting at a time. Device freezes, driver errors and corrupted audio are possible. Restart the app between changes."},
            {"Узлы GPU", "GPU nodes"}, {"Блок VAE", "VAE chunk"}, {"Перекрытие VAE", "VAE overlap"},
            {"Узлов на GPU-пакет · 1–100", "Nodes per GPU submission · 1–100"},
            {"Размер блока VAE · 64–1024", "VAE chunk size · 64–1024"},
            {"Перекрытие VAE · меньше половины блока", "VAE overlap · less than half a chunk"},
            {"Асинхронное выполнение", "Asynchronous execution"},
            {"Вернуть осторожный профиль Vulkan", "Reset to conservative Vulkan profile"},
            {"НАСТРОЙКИ ГЕНЕРАЦИИ", "GENERATION SETTINGS"},
            {"Настройки генерации", "Generation settings"},
            {"Предпрослушивание во время генерации", "Preview while generating"},
            {"МУЗЫКАЛЬНЫЙ ПЛАН · LM", "MUSICAL PLAN · LM"},
            {"Использовать языковую модель", "Use language model"},
            {"Включено: LM создаёт аудиокоды — музыкальный план для DiT — и может заполнить метаданные. Выключено: DiT генерирует напрямую по описанию и тексту песни; быстрее и без загрузки LM. Сравните оба режима: LM не гарантирует лучшее следование описанию.", "On: LM creates audio codes, a musical plan for DiT, and can fill in metadata. Off: DiT generates directly from your description and lyrics, without loading LM. Try both: LM does not guarantee better prompt adherence."},
            {"Шаги диффузии", "Diffusion steps"}, {"Шаги", "Steps"},
            {"Seed: -1 = случайный", "Seed: -1 = random"},
            {"BPM: 0 = авто", "BPM: 0 = auto"}, {"Темп · BPM", "Tempo · BPM"},
            {"Значения по умолчанию зависят от DiT: Turbo — 8 шагов и shift 3; остальные — 50 шагов и shift 1. BPM 0 выбирает языковая модель.", "DiT defaults: Turbo uses 8 steps and shift 3; other models use 50 steps and shift 1. With LM enabled, BPM 0 lets LM choose the tempo."},
            {"Сбросить настройки генерации", "Reset generation settings"},
            {"✦  Сгенерировать", "✦  Generate"}, {"■  Остановить генерацию", "■  Stop generation"},
            {"СОСТОЯНИЕ ГЕНЕРАЦИИ", "GENERATION STATUS"},
            {"Ожидание запуска", "Ready"}, {"Общее время:", "Total time:"},
            {"Время этапа:", "Stage time:"}, {"КОНСОЛЬ ДВИЖКА", "ENGINE CONSOLE"},
            {"Сообщения появятся здесь после запуска.", "Engine messages will appear here after starting."},
            {"▶  Последний трек", "▶  Last song"}, {"■  Остановить", "■  Stop"},
            {"↗  Сохранить последний WAV", "↗  Export last WAV"},
            {"Выбранный комплект найден", "Selected models are available"},
            {"Комплект не готов · GGUF-файлов:", "Models missing · GGUF files:"},
            {"Текст:", "Text encoder:"}, {"Проверка моделей перед генерацией…", "Verifying models…"},
            {"Проверка SHA-256 выбранных файлов.", "Checking SHA-256 of selected files."},
            {"Проверка ", "Verifying "}, {"Загрузка каталога Hugging Face…", "Loading Hugging Face catalog…"},
            {"Этап 1/2 · языковая модель", "Stage 1/2 · language model"},
            {"Этап 2/2 · синтез и декодирование", "Stage 2/2 · synthesis and decoding"},
            {"Без LM · синтез и декодирование", "Without LM · synthesis and decoding"},
            {"Трек готов", "Song ready"}, {"Генерация остановлена", "Generation stopped"},
            {"Ошибка генерации", "Generation failed"},
            {"Время генерации песни:", "Song generation time:"},
            {"Остановка… Дождитесь завершения текущего шага.", "Stopping… Waiting for the current step."},
            {"Остановка после текущего шага…", "Stopping after the current step…"},
            {"Ожидание сообщений движка…", "Waiting for engine messages…"},
            {"Импорт файлов… Не закрывайте приложение", "Importing files… Keep the app open"},
            {"Дождитесь завершения текущей задачи", "Wait for the current task to finish"},
            {"Дождитесь переноса данных", "Wait for data migration"},
            {"Настройки сброшены", "Settings reset"},
            {"Генерация не выполняется", "No generation is running"},
            {"Пока нет готовых треков", "No songs available yet"},
            {"Трек сохранён", "Song saved"}, {"Ошибка экспорта", "Export failed"},
            {"Ошибка воспроизведения", "Playback failed"}, {"Ошибка переноса", "Migration failed"},
            {"Каталог недоступен", "Catalog unavailable"}, {"Каталог неполный", "Incomplete catalog"},
            {"Ошибка загрузки", "Download failed"}, {"Модели готовы", "Models ready"},
            {"Языковая модель (LM)", "Language model (LM)"}, {"Текстовый энкодер", "Text encoder"},
            {"Модель DiT", "DiT model"}, {" ГБ", " GB"},
            {"нет доступных файлов", "no files available"},
            {"Отмена", "Cancel"}, {"Готово", "Done"}, {"Далее", "Next"},
            {"Скачать модели?", "Download models?"}, {"Скачать", "Download"},
            {"Понятно", "OK"}, {"Опишите музыку", "Describe the music"},
            {"Нет моделей", "Models missing"}, {"Сначала скачайте выбранные модели для этого режима.", "Download the selected models for this mode first."},
            {"Длинная генерация на Vulkan", "Long Vulkan generation"},
            {"Всё равно запустить", "Run anyway"},
            {"Ранее длинный запуск приводил к зависанию телефона. Уменьшенные GPU-пакеты не гарантируют стабильность. Запускайте на свой риск и остановите тест при сильном нагреве или торможениях.", "Long runs have previously frozen the phone. Smaller GPU submissions do not guarantee stability. Run at your own risk and stop if the phone overheats or slows down severely."},
            {"Проверьте настройки", "Check settings"}, {"Проверьте Vulkan", "Check Vulkan settings"},
            {"Шаги: 0–200, BPM: 0–300, seed: -1 или больше, shift и guidance: 0–100.", "Steps: 0–200; BPM: 0–300; seed: -1 or greater; shift and guidance: 0–100."},
            {"Узлы: 1–100; блок VAE: 64–1024; перекрытие: от 0 до значения меньше половины блока.", "Nodes: 1–100; VAE chunk: 64–1024; overlap: 0 to less than half a chunk."},
            {"Трек готов за ", "Song ready in "},
            {"Импортировано:", "Imported:"}, {"ошибок:", "errors:"},
            {"Проверка ", "Verifying "},
            {"Не удалось создать папку треков", "Could not create tracks directory"},
            {"Не удалось создать каталог моделей", "Could not create models directory"},
            {"Каталог HTTP ", "Catalog HTTP "},
            {"Слишком большой каталог", "Catalog is too large"},
            {"Каталог моделей пуст", "Model catalog is empty"},
            {"Недостаточно свободного места", "Not enough free space"},
            {"Не удалось удалить неполный файл", "Could not delete incomplete file"},
            {"Сервер вернул неверный диапазон", "Server returned an invalid range"},
            {"Размер файла превышает ожидаемый", "File exceeds expected size"},
            {"Ошибка размера или SHA-256: ", "Size or SHA-256 mismatch: "},
            {"Повторите загрузку.", "Retry the download."},
            {"Не удалось сохранить ", "Could not save "},
            {"Повреждён или несовместим: ", "Corrupt or incompatible: "},
            {"Удалите файл вручную через настройки приложения и повторите загрузку.", "Delete the file in the app and retry the download."},
            {"Размер выбранного комплекта:", "Selected model size:"},
            {"Для генерации также потребуется несколько гигабайт ОЗУ. Рекомендуется Wi-Fi и зарядное устройство.", "Generation also needs several GB of RAM. Wi-Fi and a charger are recommended."}
        };
        for (String[] entry : entries) EN.put(entry[0], entry[1]);
    }
    static String translate(Context c, CharSequence value) {
        String text = value == null ? "" : value.toString();
        if (!english(c)) return text;
        // Prefer complete matches before translating fragments of status lines.
        if (EN.containsKey(text)) return EN.get(text);
        for (Map.Entry<String, String> entry : EN.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        return text;
    }
}
