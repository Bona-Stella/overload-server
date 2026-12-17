#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname -- "$0")"

if [[ ! -f review.env ]]; then
  printf '%s\n' 'Copy review.env.example to review.env and set its values.' >&2
  exit 1
fi
source ./review.env

spring_env() {
  export SPRING_PROFILES_ACTIVE=private-review
  export EMAIL_LOGIN_ENABLED=false OTP_EMAIL_ENABLED=false GOOGLE_OIDC_ENABLED=false GOOGLE_REAUTH_ENABLED=false
  export OVERLOAD_PUBLIC_DEMO_LOGIN_ENABLED=false OVERLOAD_LOCAL_CATALOG_LOGIN_ENABLED=false
  export OVERLOAD_APP_LATEST_VERSION=0.15.3 OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION=0.13.0
  export SERVER_ADDRESS=127.0.0.1 SERVER_PORT="${REVIEW_APP_PORT:-8080}"
  export SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:${REVIEW_POSTGRES_PORT:-16484}/overload_catalog_dev"
  export SPRING_DATASOURCE_USERNAME=overload_review SPRING_DATASOURCE_PASSWORD="${POSTGRES_PASSWORD:?Set POSTGRES_PASSWORD}"
  export EMAIL_AES_KEY="${EMAIL_AES_KEY:?Set EMAIL_AES_KEY}" EMAIL_SEARCH_HMAC_KEY="${EMAIL_SEARCH_HMAC_KEY:?Set EMAIL_SEARCH_HMAC_KEY}"
}

case "${1:-}" in
  init)
    spring_env
    docker compose --env-file review.env up --detach --wait postgres
    exec java -Dloader.main=com.overload.overload_server.account.PrivateReviewAccounts \
      -cp overload-server.jar org.springframework.boot.loader.launch.PropertiesLauncher
    ;;
  app)
    spring_env
    export OVERLOAD_PRIVATE_REVIEW_PROXY_KEY="${OVERLOAD_PRIVATE_REVIEW_PROXY_KEY:?Set the private proxy key}"
    exec java -jar overload-server.jar
    ;;
  proxy)
    : "${REVIEW_HOST:?Set REVIEW_HOST}" "${REVIEW_DEVELOPER_HASH:?Set REVIEW_DEVELOPER_HASH}" "${REVIEW_DEMO_HASH:?Set REVIEW_DEMO_HASH}"
    if [[ ! "${OVERLOAD_PRIVATE_REVIEW_PROXY_KEY:-}" =~ ^[[:xdigit:]]{64}$ ]] || [[ "$REVIEW_DEVELOPER_HASH" == "$REVIEW_DEMO_HASH" ]]; then
      printf '%s\n' 'Set a 32-byte hexadecimal proxy key and separate password hashes.' >&2
      exit 1
    fi
    export REVIEW_HOST REVIEW_DEVELOPER_HASH REVIEW_DEMO_HASH OVERLOAD_PRIVATE_REVIEW_PROXY_KEY
    export REVIEW_APP_PORT="${REVIEW_APP_PORT:-8080}" REVIEW_PWA_ROOT="$PWD/pwa"
    exec caddy run --config Caddyfile --adapter caddyfile
    ;;
  *)
    printf '%s\n' 'Usage: bash review.sh init|app|proxy' >&2
    exit 2
    ;;
esac

