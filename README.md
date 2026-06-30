# OpenAiRAG

Проект индексирует локальную базу документов, строит embeddings через Ollama, сохраняет чанки в SQLite и умеет отвечать на вопросы в двух режимах: `without RAG` и `with RAG`. Генерация ответов для `ask`, `compare` и `evaluate` идет через OpenAI, а Ollama остается источником embeddings для индексации и retrieval.

## Требования

- JDK 21
- Запущенный Ollama на `http://127.0.0.1:11434`
- Загруженная embedding-модель `nomic-embed-text:latest`
- OpenAI API key
- OpenAI-модель для ответов

OpenAI-конфигурация читается в таком порядке:

1. CLI-аргументы `--openai-api-key`, `--openai-base-url`, `--openai-model`
2. Переменные окружения `OPENAI_API_KEY`, `OPENAI_BASE_URL`, `OPENAI_MODEL`
3. `local.properties` в корне проекта:

```properties
openai.api.key=...
openai.baseUrl=https://api.openai.com/v1
openai.model=gpt-4o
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

В этом режиме вопрос отправляется напрямую в OpenAI без поиска чанков. Ollama для него не нужен.

### 3. Один вопрос с RAG

```bash
./gradlew run --args='ask --rag --question "What architecture layers does Now in Android use?"'
```

В этом режиме происходит цепочка:

`question -> OpenAI tool call search_repository -> local retrieval -> final answer`

По умолчанию retrieval использует стратегию `PARAGRAPH_AWARE`. Для retrieval по-прежнему нужен Ollama, потому что query embedding должен быть совместим с индексом.

### 4. Сравнение ответа без RAG и с RAG

```bash
./gradlew run --args='compare --question "How is data synchronization implemented in the project?"'
```

Команда печатает:

- ответ модели без RAG
- ответ модели с RAG через OpenAI tool-calling
- retrieved chunks для RAG-режима

### 5. Контрольный прогон по 10 вопросам

```bash
./gradlew run --args='evaluate'
```

Запуск с русским набором вопросов:

```bash
./gradlew run --args='evaluate --control-questions CONTROL_QUESTIONS.ru.md'
```

Команда читает набор из `CONTROL_QUESTIONS.md`, прогоняет 10 контрольных вопросов по базе `Now in Android` и сохраняет сравнение качества. Рядом также есть русский вариант `CONTROL_QUESTIONS.ru.md`.

Артефакты:

- `artifacts/rag-quality-comparison.json`
- `artifacts/rag-quality-comparison.md`

В отчете для каждого вопроса есть:

- expectation
- expected sources
- answer without RAG
- answer with RAG
- retrieved evidence
- heuristic coverage summary

## Параметры для `ask`, `compare`, `evaluate`

```text
--output-dir <dir>
--sqlite-path <path>
--ollama-url <url>
--openai-api-key <key>
--openai-base-url <url>
--openai-model <model>
--strategy <FIXED_SIZE|STRUCTURE_AWARE|PARAGRAPH_AWARE>
--top-k <n>
--control-questions <path>
```

Пример с явной OpenAI-моделью и стратегией:

```bash
./gradlew run --args='compare --question "How are screenshot tests described in the documentation?" --openai-model gpt-4o --strategy PARAGRAPH_AWARE --top-k 4'
```

## Важное замечание

Для режимов `ask --rag`, `compare` и `evaluate` индекс должен уже существовать. Если `artifacts/rag-index.sqlite` еще не создан, сначала выполните `index`.

Для `ask --no-rag` индекс и Ollama не нужны.

Для `ask --rag`, `compare` и `evaluate` нужны:

- готовый SQLite-индекс
- доступный OpenAI API
- доступный Ollama для query embeddings


Контрольные вопросы теперь живут в `CONTROL_QUESTIONS.md`, а русский вариант в `CONTROL_QUESTIONS.ru.md`, поэтому их можно править отдельно от Kotlin-кода.
