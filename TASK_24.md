# TASK 24

## Что сделали сегодня

Сегодня мы доработали `improved RAG` под задачу:

- обязательные источники в каждом grounded-ответе
- обязательные цитаты из найденных чанков
- анти-галлюцинационный режим `не знаю`, если контекст ниже порога релевантности
- интерактивное уточнение вопроса через консоль

Основная идея была такой:

1. не доверять LLM генерацию источников и цитат
2. собирать `sources` и `quotes` детерминированно из retrieval
3. если после `improved retrieval` не осталось подходящих чанков, не вызывать финальную LLM для ответа
4. останавливать процесс и ждать уточнение пользователя

## Что реализовано

### 1. Grounded-формат ответа

Обновлен агент:

- `src/main/kotlin/org/example/rag/agent/RagAgent.kt`

Добавлено:

- `AnswerStatus`
  - `ANSWERED`
  - `NEEDS_CLARIFICATION`
- `AnswerSource`
- `AnswerQuote`
- расширенный `AgentAnswer`

Теперь ответ агента содержит:

- `status`
- `answer`
- `sources`
- `quotes`
- retrieval trace

### 2. Источники и цитаты теперь собираются кодом, а не LLM

В `RagAgent` изменена логика ответа с RAG:

- LLM по-прежнему генерирует только текст ответа
- `sources` собираются из `retrievedChunks`
- `quotes` извлекаются как реальные фрагменты текста retrieved chunk

Что это дает:

- модель не может выдумать источник
- модель не может выдумать цитату
- цитаты всегда проверяемо принадлежат реальному чанку

### 3. Правило “не знаю” при слабом контексте

Если в `IMPROVED` режиме после фильтрации по `relevanceThreshold` не осталось релевантных чанков:

- агент возвращает `status = NEEDS_CLARIFICATION`
- пишет:
  - `Не знаю. В найденном контексте недостаточно релевантной информации.`
- добавляет prompt на уточнение вопроса

Важно:

- в этом случае финальный chat completion для ответа не вызывается
- это и есть основной анти-галлюцинационный барьер

### 4. Интерактивный цикл уточнений в консоли

Добавлен новый компонент:

- `src/main/kotlin/org/example/rag/agent/GroundedConversationRunner.kt`

Что он делает:

1. запускает запрос к агенту
2. если агент вернул `NEEDS_CLARIFICATION`, останавливается
3. ждет ввод пользователя в консоли
4. собирает новый вопрос как:

`original question + clarification`

5. повторяет retrieval и ответ

Так реализован диалоговый режим поверх retrieval/agent-логики без смешивания консольного UI и inference-слоя.

### 5. Обновлен CLI

Обновлен:

- `src/main/kotlin/org/example/Main.kt`

Что изменилось:

- `ask --rag` теперь печатает:
  - `status`
  - `answer`
  - `sources`
  - `quotes`
  - retrieval diagnostics
- если агенту нужен `clarification`, процесс ждет ответ пользователя в консоли
- `compare` тоже поддерживает интерактивное уточнение для `improved RAG`
- `evaluate` теперь работает через тот же интерактивный цикл

Также улучшен консольный вывод:

- между вопросами в `evaluate` добавлен пустой отступ, чтобы ответы не слипались

### 6. Evaluation переведен на grounded-проверку

Сильно обновлен evaluation-слой:

- `src/main/kotlin/org/example/rag/eval/RagEvaluation.kt`

Что изменилось:

- evaluation теперь ориентирован на `improved RAG`
- поддерживаются интерактивные уточнения в процессе прогона
- в отчет попадают:
  - `sources`
  - `quotes`
  - история уточнений
  - retrieval diagnostics

Добавлены новые проверки:

- `hasSources`
- `hasQuotes`
- `answerMatchesQuotes`
- `quotesAreExtractive`
- `expectationCoverage`
- `quoteCoverage`
- `groundedCoverage`

Смысл:

- есть ли источники в каждом ответе
- есть ли цитаты в каждом ответе
- поддерживается ли смысл ответа найденными цитатами

### 7. Обновлен markdown/json reporter

Обновлен:

- `src/main/kotlin/org/example/rag/eval/RagEvaluationReporter.kt`

Теперь отчет пишет:

- финальный grounded-ответ по каждому вопросу
- `sources`
- `quotes`
- число уточнений
- финальный статус ответа
- coverage по answer/quotes/groundedness
- retrieval diagnostics

### 8. Retrieval-модели дополнены source

Обновлены:

- `src/main/kotlin/org/example/rag/retrieval/RetrievalModels.kt`
- `src/main/kotlin/org/example/rag/retrieval/RagRetriever.kt`

Что добавлено:

- в `RetrievedChunk` добавлено поле `source`

Это нужно для корректного формирования grounded-ответа и отчетов.

### 9. Обновлены тесты

Обновлены:

- `src/test/kotlin/org/example/rag/RagWorkflowTest.kt`

Добавлено покрытие на:

- наличие `sources` в grounded-ответе
- наличие `quotes` в grounded-ответе
- extractive quotes из retrieved chunks
- `NEEDS_CLARIFICATION` при слабом контексте
- интерактивный цикл с уточнением
- grounded evaluation metrics

## Порог релевантности

По умолчанию для `improved RAG` используется:

- `relevanceThreshold = 0.45`

Где это задается:

- `src/main/kotlin/org/example/Main.kt`

Через CLI можно переопределить:

```text
--relevance-threshold <0..1>
```

Пример:

```bash
./gradlew run --args='ask --rag --question "How does this repository implement iOS SwiftUI navigation and Core Data migrations?" --relevance-threshold 0.55'
```

## Примеры запуска

### Один вопрос с grounded-ответом

```bash
./gradlew run --args='ask --rag --question "What architecture layers does Now in Android use?" --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on --chat-timeout-minutes 20'
```

### Полный интерактивный evaluation-прогон

```bash
./gradlew run --args='evaluate --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on --chat-timeout-minutes 20'
```

### Полный прогон с русским набором вопросов

```bash
./gradlew run --args='evaluate --control-questions CONTROL_QUESTIONS.ru.md --llm-model qwen2.5:7b-instruct --strategy PARAGRAPH_AWARE --top-k-before 8 --top-k-after 4 --relevance-threshold 0.45 --query-rewrite on --chat-timeout-minutes 20'
```

## Проверка и результат

### Юнит- и интеграционные тесты

Прогнали:

```bash
GRADLE_USER_HOME=/tmp/openairag-gradle ./gradlew test
```

Результат:

- `BUILD SUCCESSFUL`

## Практический итог

Сегодня `improved RAG` был доведен до grounded-режима:

- ответы теперь сопровождаются обязательными источниками
- ответы теперь сопровождаются обязательными цитатами
- при слабом контексте система не пытается угадывать, а говорит `не знаю`
- пользователь может уточнить вопрос прямо в консоли
- evaluation теперь проверяет не только текст ответа, но и его опору на найденный контекст
