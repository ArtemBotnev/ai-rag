# OpenAiRAG

Проект индексирует локальную базу документов, строит embeddings через Ollama, сохраняет чанки в SQLite и умеет отвечать на вопросы в трех режимах:

- `without RAG`
- `baseline RAG`
- `improved RAG`

`improved RAG` добавляет второй этап после vector search:

`question -> query rewrite -> top-K candidates -> relevance filter/reranker -> filtered context -> LLM`

Для `improved RAG` ответы теперь возвращаются в grounded-формате:

- `answer`
- `sources` (`source`, `filePath`, `section`, `chunkId`)
- `quotes` (дословные фрагменты из найденных чанков)

Если после improved retrieval не осталось релевантных чанков выше порога, агент отвечает `Не знаю` и останавливается, чтобы запросить уточнение в консоли.

## Требования

- JDK 21
- Запущенный Ollama на `http://127.0.0.1:11434`
- Загруженная embedding-модель `nomic-embed-text:latest`
- Текстовая LLM-модель для ответов

Если переменная `OLLAMA_LLM_MODEL` не задана, приложение пытается выбрать первую не-embedding модель из `ollama tags`.

Для медленных локальных моделей можно увеличить timeout chat-запроса. По умолчанию проект ждет `15` минут на один ответ LLM.

## Быстрый запуск Ollama

В проекте есть скрипт:

```bash
scripts/start-ollama.sh
```

Что он делает:

1. Ищет Ollama сначала в `.tools/ollama/bin/ollama`, потом в `PATH`
2. Проверяет, отвечает ли локальный API на `http://127.0.0.1:11434`
3. Если сервер не поднят, запускает `ollama serve`
4. Подтягивает `nomic-embed-text:latest` и chat-модель

По умолчанию chat-модель для скрипта: `qwen2.5:7b-instruct`. Ее можно переопределить:

```bash
scripts/start-ollama.sh --llm-model qwen2.5:7b-instruct
```

Если нужно только поднять сервер без загрузки моделей:

```bash
scripts/start-ollama.sh --skip-pull
```

После запуска можно выставить:

```bash
export OLLAMA_LLM_MODEL=qwen2.5:7b-instruct
```

## Режимы `Main.kt`

### 1. Индексация

Запуск по умолчанию:

```bash
./gradlew run
```

Явный запуск:

```bash
./gradlew run --args='index source/nowinandroid-main artifacts'
```

Или через именованные параметры:

```bash
./gradlew run --args='index --source-root source/nowinandroid-main --output-dir artifacts'
```

Что делает режим `index`:

1. Загружает документы из `sourceRoot`
2. Строит чанки стратегиями `FIXED_SIZE`, `STRUCTURE_AWARE`, `PARAGRAPH_AWARE`
3. Получает embeddings через Ollama
4. Сохраняет индекс в SQLite
5. Пишет отчет по сравнению чанкинга

Артефакты в `outputDir`:

- `rag-index.sqlite`
- `chunking-comparison.json`
- `chunking-comparison.md`

### 2. Один вопрос без RAG

```bash
./gradlew run --args='ask --no-rag --question "What architecture layers does Now in Android use?"'
```

В этом режиме вопрос отправляется напрямую в LLM без поиска чанков.

### 3. Один вопрос с RAG

```bash
./gradlew run --args='ask --rag --question "What architecture layers does Now in Android use?"'
```

По умолчанию `ask --rag` использует `IMPROVED` retrieval mode.

Цепочка для `IMPROVED` режима:

`question -> query rewrite -> retrieve top-K-before -> filter/rerank -> top-K-after -> question + context -> LLM`

Для возврата к baseline retrieval:

```bash
./gradlew run --args='ask --rag --retrieval-mode BASELINE --question "What architecture layers does Now in Android use?"'
```

По умолчанию retrieval использует стратегию `PARAGRAPH_AWARE`.

### 4. Сравнение `without RAG`, `baseline RAG` и `improved RAG`

```bash
./gradlew run --args='compare --question "How is data synchronization implemented in the project?"'
```

Команда печатает:

- ответ модели без RAG
- ответ модели с baseline RAG
- ответ модели с improved RAG
- `sources` и `quotes` для improved RAG
- retrieved chunks и retrieval diagnostics для RAG-режимов

Если improved режиму не хватает контекста, процесс остановится и попросит уточнение в консоли.

### 5. Контрольный прогон по 10 вопросам

```bash
./gradlew run --args='evaluate'
```

Запуск с русским набором вопросов:

```bash
./gradlew run --args='evaluate --control-questions CONTROL_QUESTIONS.ru.md'
```

Команда читает набор из `CONTROL_QUESTIONS.md`, прогоняет 10 контрольных вопросов только через `improved RAG` и сохраняет grounded-отчет.

Рядом также есть русский вариант `CONTROL_QUESTIONS.ru.md`.

Артефакты:

- `artifacts/rag-quality-comparison.json`
- `artifacts/rag-quality-comparison.md`

Во время `evaluate` процесс тоже останавливается, если агенту нужно уточнение. После ввода уточнения evaluation продолжает идти дальше.

В отчете для каждого вопроса есть:

- финальный ответ `improved RAG`
- `sources`
- `quotes`
- история уточнений, если они были
- rewritten query для improved режима
- candidates before filter
- discarded chunks
- retrieved evidence
- проверки:
  - есть ли источники
  - есть ли цитаты
  - покрывают ли цитаты смысл ответа

## Общие параметры для `ask`, `compare`, `evaluate`

```text
--output-dir <dir>
--sqlite-path <path>
--ollama-url <url>
--llm-model <model>
--chat-timeout-minutes <n>
--strategy <FIXED_SIZE|STRUCTURE_AWARE|PARAGRAPH_AWARE>
--retrieval-mode <BASELINE|IMPROVED>
--top-k <n>
--top-k-before <n>
--top-k-after <n>
--relevance-threshold <0..1>
--query-rewrite <on|off>
--control-questions <path>
```

Пояснение по retrieval-параметрам:

- `--top-k` - совместимый короткий параметр для итогового числа чанков после retrieval
- `--top-k-before` - сколько кандидатов взять до фильтрации в improved режиме
- `--top-k-after` - сколько чанков оставить после фильтрации
- `--relevance-threshold` - порог отсечения нерелевантных кандидатов в improved режиме
- `--query-rewrite` - включить или выключить rewrite вопроса перед поиском

Пример с явной моделью, стратегией и improved retrieval:

```bash
./gradlew run --args='compare --question "How are screenshot tests described in the documentation?" --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on'
```

Пример baseline retrieval без rewrite и фильтра:

```bash
./gradlew run --args='ask --rag --retrieval-mode BASELINE --question "How are screenshot tests described in the documentation?" --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k 4'
```

Пример с увеличенным timeout:

```bash
./gradlew run --args='ask --rag --question "What architecture layers does Now in Android use?" --llm-model qwen2.5:7b-instruct --chat-timeout-minutes 20'
```

## Важное замечание

Для режимов `ask --rag`, `compare` и `evaluate` индекс должен уже существовать. Если `artifacts/rag-index.sqlite` еще не создан, сначала выполните `index`.

Контрольные вопросы теперь живут в `CONTROL_QUESTIONS.md`, а русский вариант в `CONTROL_QUESTIONS.ru.md`, поэтому их можно править отдельно от Kotlin-кода.
