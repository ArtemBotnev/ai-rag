# TASK 23

## Что сделали сегодня

Сегодня мы доработали RAG-пайплайн проекта и перевели его из простой схемы `vector top-K -> LLM` в сравнение трех режимов:

- `without RAG`
- `baseline RAG`
- `improved RAG`

Основная цель была такой:

1. добавить второй этап после поиска
2. настроить порог отсечения нерелевантных результатов
3. разделить `top-K` до и после фильтрации
4. добавить `query rewrite`
5. сравнивать baseline и improved режимы в `compare` и `evaluate`

## Что реализовано

### 1. Новый retrieval API

Добавлены новые модели для retrieval:

- `RetrievalMode`
- `RetrievalConfig`
- `RetrievalResult`
- расширенный `RetrievedChunk`

Файл:

- `src/main/kotlin/org/example/rag/retrieval/RetrievalModels.kt`

Что это дало:

- явное разделение `BASELINE` и `IMPROVED`
- хранение `topKBefore`, `topKAfter`, `relevanceThreshold`
- сохранение retrieval diagnostics для отчетов

### 2. Improved retrieval после vector search

Переписан retriever:

- baseline режим оставлен как обычный cosine top-K
- improved режим делает расширенный candidate retrieval
- потом запускает `filter/rerank`

Файл:

- `src/main/kotlin/org/example/rag/retrieval/RagRetriever.kt`

Новая цепочка в improved режиме:

`question -> query rewrite -> retrieve top-K-before -> filter/rerank -> top-K-after -> LLM`

Реализованный rerank использует:

- similarity score
- rank в первоначальной выдаче
- пересечение терминов вопроса с `filePath`
- пересечение с `title`
- пересечение с `section`
- пересечение с текстом чанка

Также добавлен порог `relevanceThreshold`, чтобы отбрасывать слабые кандидаты до финального prompt.

### 3. Query rewrite

Добавлен отдельный компонент для rewrite запроса:

- `src/main/kotlin/org/example/rag/agent/QueryRewriter.kt`

Что он делает:

- берет исходный вопрос
- просит LLM вернуть компактный retrieval query
- сохраняет только короткий технический запрос без объяснений

Это подключено в агент:

- `src/main/kotlin/org/example/rag/agent/RagAgent.kt`

### 4. Агент теперь хранит retrieval trace

`RagAgent` теперь:

- умеет отвечать с `RetrievalConfig`
- передает в ответ не только финальные чанки
- но и полную информацию о retrieval-цепочке

В результате в ответе доступны:

- rewritten query
- кандидаты до фильтрации
- финальные чанки
- отброшенные чанки

### 5. Обновлен CLI

Обновлен `Main.kt`:

- `src/main/kotlin/org/example/Main.kt`

Добавлены параметры:

- `--retrieval-mode <BASELINE|IMPROVED>`
- `--top-k-before <n>`
- `--top-k-after <n>`
- `--relevance-threshold <0..1>`
- `--query-rewrite <on|off>`

Старый `--top-k` оставлен как alias для итогового `top-K-after`.

Важно:

- `ask --rag` теперь по умолчанию использует `IMPROVED`
- `compare` теперь сравнивает `without RAG`, `baseline RAG`, `improved RAG`
- `evaluate` теперь тоже прогоняет три режима

### 6. Полностью обновлена evaluation-модель

Обновлен evaluation-слой:

- `src/main/kotlin/org/example/rag/eval/RagEvaluation.kt`

Что изменилось:

- вместо одного `withRag` теперь есть
  - `baselineRag`
  - `improvedRag`
- summary теперь считает отдельно победы:
  - `baselineRagWins`
  - `improvedRagWins`
  - `withoutRagWins`
- в отчет пишутся retrieval diagnostics

### 7. Обновлен markdown/json reporter

Обновлен reporter:

- `src/main/kotlin/org/example/rag/eval/RagEvaluationReporter.kt`

Теперь в отчетах есть:

- baseline и improved метрики отдельно
- rewritten query
- candidates before filter
- discarded by filter
- финальные retrieved evidence

### 8. Обновлен README

Обновлен:

- `README.md`

Что добавлено:

- описание трех режимов
- новая retrieval-цепочка improved режима
- новые CLI-параметры
- новые примеры запуска `compare` и `evaluate`

### 9. Добавлен отдельный документ с объяснением пайплайна

Создан файл:

- `RAG_PIPELINE_EXPLANATION.md`

В нем разобрана вся последовательность:

`question -> query rewrite -> retrieve top-K-before -> filter/rerank -> top-K-after -> question + context -> LLM`

## Что изменилось в тестах

Обновлены тесты:

- `src/test/kotlin/org/example/rag/RagWorkflowTest.kt`

Добавлено:

- проверка improved retrieval с rerank/filter
- проверка three-way evaluation
- адаптация fake chat client под query rewrite

## Проверка и результат

### Юнит- и интеграционные тесты

Прогнали:

```bash
GRADLE_USER_HOME=/tmp/openairag-gradle ./gradlew test
```

Результат:

- `BUILD SUCCESSFUL`

### Реальный запуск с Ollama

Что сделали:

1. проверили наличие индекса в `artifacts/rag-index.sqlite`
2. подняли локальный `ollama serve`
3. проверили модели:
   - `qwen2.5:7b-instruct`
   - `nomic-embed-text:latest`
4. начали реальный `evaluate`

Что выяснилось:

- локальный запуск работает
- модель грузится и отвечает
- но evaluation на локальной машине идет долго, особенно на больших prompt и при прогоне нескольких режимов подряд

Во время живого прогона пользователь остановил процесс, поэтому полный финальный прогон `evaluate` сегодня не был доведен до конца в рамках сессии.

## Артефакты и отчеты

В `artifacts/` теперь используются обновленные форматы отчетов:

- `artifacts/rag-quality-comparison.json`
- `artifacts/rag-quality-comparison.md`

Новая схема включает:

- `baselineTopK`
- `improvedTopKBefore`
- `improvedTopKAfter`
- `improvedRelevanceThreshold`
- `queryRewriteEnabled`
- `baselineRag`
- `improvedRag`
- retrieval diagnostics

## Готовые аргументы для запуска

Для сравнения одного вопроса:

```text
compare --question "How is data synchronization implemented in the project?" --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on --chat-timeout-minutes 20
```

Для полного evaluation:

```text
evaluate --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on --chat-timeout-minutes 20
```

Для русского набора вопросов:

```text
evaluate --control-questions CONTROL_QUESTIONS.ru.md --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on --chat-timeout-minutes 20
```

## Практический итог

По факту сегодня мы сделали не косметическое изменение, а полноценный апгрейд retrieval-пайплайна:

- добавили второй этап после поиска
- ввели управляемую фильтрацию нерелевантных результатов
- разделили retrieval на `baseline` и `improved`
- добавили query rewrite
- встроили сравнение режимов в `compare` и `evaluate`
- расширили отчеты так, чтобы можно было анализировать не только ответы модели, но и качество самого retrieval

## Что логично делать дальше

Следующий практичный шаг:

1. прогнать полный `evaluate` до конца на локальном Ollama
2. посмотреть, как ведут себя:
   - `top-k-before`
   - `top-k-after`
   - `relevance-threshold`
3. подобрать более удачный threshold по реальным вопросам
4. сравнить, где improved режим реально выигрывает, а где может переусложнять retrieval
