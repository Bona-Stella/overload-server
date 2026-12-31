# Optional app routing reference for an existing HOMELAB Caddy site.
# The import argument is the client address validated by that site's ingress.
header {
    Strict-Transport-Security "max-age=31536000"
    X-Content-Type-Options "nosniff"
    X-Frame-Options "DENY"
    Referrer-Policy "no-referrer"
    Permissions-Policy "camera=(), microphone=(), geolocation=()"
    Content-Security-Policy "script-src 'self' 'sha256-kEzKN0M3OVGMsOlD/lT1qBzcJiNh819FuDq3i8q5HuA=' 'sha256-QQVnDalJz5+wN++HcnHVwkhGaCJE7WQ1TKfgSTvmPsY=' 'sha256-0TlT9mVexAqbymg/TI0b4tWl1JLWB7LNqZucgtfB6eo='; base-uri 'self'; object-src 'none'; frame-ancestors 'none'; form-action 'self'; media-src 'self' https://cdn.exercisedb.dev"
    -Server
}

@private path /actuator /actuator/* /_ops /_ops/* /api/v1/admin /api/v1/admin/*
handle @private {
    header Cache-Control "no-store"
    respond 404
}

# A segment starting with a dot at any depth, /.well-known included: no app or API path uses one.
@hidden path_regexp /\.
handle @hidden {
    header Cache-Control "no-store"
    respond 404
}

@backend path /api /api/* /oauth2 /oauth2/* /login/oauth2/* /auth/google/*
handle @backend {
    request_body {
        max_size 6000000
    }
    reverse_proxy {$SPRING_UPSTREAM} {
        header_up X-Overload-Client-IP {args[0]}
        header_up -CF-Connecting-IP
        header_up -X-Real-IP
        header_up -Forwarded
        header_up -X-Overload-Management-Key
        header_down Cache-Control "no-store"
    }
}

@shell path / /index.html /app-recovery.html /sw.js /release.json /terms /privacy /account /account/* /auth/complete
header @shell Cache-Control "no-store"
@assets path /assets/*
header @assets Cache-Control "public, max-age=31536000, immutable"

handle {
    root * {$PWA_ROOT}
    try_files {path} /index.html
    file_server
}
