#!/usr/bin/env bash

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCAL_OLLAMA_BIN="$ROOT_DIR/.tools/ollama/bin/ollama"
DEFAULT_OLLAMA_URL="http://127.0.0.1:11434"
DEFAULT_EMBED_MODEL="nomic-embed-text:latest"
DEFAULT_LLM_MODEL="${OLLAMA_LLM_MODEL:-qwen2.5:7b-instruct}"
OLLAMA_URL="$DEFAULT_OLLAMA_URL"
EMBED_MODEL="$DEFAULT_EMBED_MODEL"
LLM_MODEL="$DEFAULT_LLM_MODEL"
SKIP_PULL=0
LOG_FILE="$ROOT_DIR/.ollama/ollama-serve.log"
PID_FILE="$ROOT_DIR/.ollama/ollama-serve.pid"
OLLAMA_HOME_DIR="$ROOT_DIR/.ollama/home"
OLLAMA_MODELS_DIR="$ROOT_DIR/.ollama/models"

usage() {
  cat <<EOF
Usage: scripts/start-ollama.sh [options]

Options:
  --ollama-url <url>     Ollama base URL. Default: $DEFAULT_OLLAMA_URL
  --embed-model <model>  Embedding model to ensure. Default: $DEFAULT_EMBED_MODEL
  --llm-model <model>    Chat model to ensure. Default: $DEFAULT_LLM_MODEL
  --skip-pull            Do not run 'ollama pull' for models.
  --help                 Show this help.

Examples:
  scripts/start-ollama.sh
  scripts/start-ollama.sh --llm-model qwen2.5:7b-instruct
  scripts/start-ollama.sh --skip-pull
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --ollama-url)
      OLLAMA_URL="${2:?missing value for --ollama-url}"
      shift 2
      ;;
    --embed-model)
      EMBED_MODEL="${2:?missing value for --embed-model}"
      shift 2
      ;;
    --llm-model)
      LLM_MODEL="${2:?missing value for --llm-model}"
      shift 2
      ;;
    --skip-pull)
      SKIP_PULL=1
      shift
      ;;
    --help|-h)
      usage
      exit 0
      ;;
    *)
      echo "Unknown argument: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

pick_ollama_bin() {
  if [[ -x "$LOCAL_OLLAMA_BIN" ]]; then
    printf '%s\n' "$LOCAL_OLLAMA_BIN"
    return
  fi
  if command -v ollama >/dev/null 2>&1; then
    command -v ollama
    return
  fi
  echo "Ollama binary not found. Expected either $LOCAL_OLLAMA_BIN or 'ollama' in PATH." >&2
  exit 1
}

OLLAMA_BIN="$(pick_ollama_bin)"

run_ollama() {
  HOME="$OLLAMA_HOME_DIR" OLLAMA_MODELS="$OLLAMA_MODELS_DIR" "$OLLAMA_BIN" "$@"
}

healthcheck() {
  curl -fsS "$OLLAMA_URL/api/tags" >/dev/null 2>&1
}

wait_for_ollama() {
  local attempts=30
  local delay=1
  for ((i=1; i<=attempts; i++)); do
    if healthcheck; then
      return 0
    fi
    sleep "$delay"
  done
  return 1
}

mkdir -p "$ROOT_DIR/.ollama"
mkdir -p "$OLLAMA_HOME_DIR" "$OLLAMA_MODELS_DIR"

if healthcheck; then
  echo "Ollama is already responding at $OLLAMA_URL"
else
  echo "Starting Ollama from $OLLAMA_BIN"
  nohup env HOME="$OLLAMA_HOME_DIR" OLLAMA_MODELS="$OLLAMA_MODELS_DIR" "$OLLAMA_BIN" serve >"$LOG_FILE" 2>&1 &
  OLLAMA_PID=$!
  echo "$OLLAMA_PID" >"$PID_FILE"

  if ! wait_for_ollama; then
    echo "Ollama did not become ready at $OLLAMA_URL" >&2
    echo "Log: $LOG_FILE" >&2
    exit 1
  fi

  echo "Ollama is up at $OLLAMA_URL (pid $OLLAMA_PID)"
  echo "Log: $LOG_FILE"
fi

if [[ "$SKIP_PULL" -eq 0 ]]; then
  echo "Ensuring embedding model: $EMBED_MODEL"
  run_ollama pull "$EMBED_MODEL"

  echo "Ensuring chat model: $LLM_MODEL"
  run_ollama pull "$LLM_MODEL"
else
  echo "Skipping model pull step"
fi

cat <<EOF

Ready.

Recommended env:
  export OLLAMA_LLM_MODEL="$LLM_MODEL"

Examples:
  ./gradlew run
  ./gradlew run --args='compare --question "How is data synchronization implemented in the project?" --llm-model $LLM_MODEL'
EOF
