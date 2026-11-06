<?php

declare(strict_types=1);

require_once __DIR__ . '/config.php';

date_default_timezone_set('UTC');

function nitg_now_db(): string
{
    return gmdate('Y-m-d H:i:s');
}

function nitg_now_iso8601(): string
{
    return gmdate('c');
}

function nitg_db(): PDO
{
    static $pdo = null;
    if ($pdo instanceof PDO) {
        return $pdo;
    }

    $dir = dirname(NITG_DB_PATH);
    if (!is_dir($dir)) {
        @mkdir($dir, 0770, true);
    }

    $pdo = new PDO('sqlite:' . NITG_DB_PATH);
    $pdo->setAttribute(PDO::ATTR_ERRMODE, PDO::ERRMODE_EXCEPTION);
    $pdo->setAttribute(PDO::ATTR_DEFAULT_FETCH_MODE, PDO::FETCH_ASSOC);
    $pdo->exec('PRAGMA foreign_keys = ON');
    $pdo->exec('PRAGMA journal_mode = WAL');

    return $pdo;
}

function nitg_request_path(): string
{
    $path = parse_url((string)($_SERVER['REQUEST_URI'] ?? '/'), PHP_URL_PATH);
    $path = is_string($path) ? $path : '/';
    if ($path === '') {
        return '/';
    }
    if ($path !== '/' && str_ends_with($path, '/')) {
        $path = rtrim($path, '/');
    }
    return $path;
}

function nitg_is_api_request(): bool
{
    return str_starts_with(nitg_request_path(), '/api/v1/');
}

function nitg_json_response(array $payload, int $status = 200): void
{
    if (!headers_sent()) {
        http_response_code($status);
        header('Content-Type: application/json; charset=utf-8');
    }
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function nitg_read_json_body(): array
{
    $raw = file_get_contents('php://input');
    if (!is_string($raw) || trim($raw) === '') {
        return [];
    }
    $data = json_decode($raw, true);
    return is_array($data) ? $data : [];
}

function nitg_random_id(string $prefix): string
{
    return $prefix . bin2hex(random_bytes(8));
}

function nitg_h(?string $value): string
{
    return htmlspecialchars((string)$value, ENT_QUOTES | ENT_SUBSTITUTE, 'UTF-8');
}

function nitg_redirect(string $path): void
{
    if (!headers_sent()) {
        header('Location: ' . $path, true, 302);
    }
    exit;
}

function nitg_start_session(): void
{
    if (PHP_SAPI === 'cli') {
        return;
    }

    if (session_status() === PHP_SESSION_ACTIVE) {
        return;
    }

    session_name(NITG_SESSION_NAME);

    $isHttps = (!empty($_SERVER['HTTPS']) && $_SERVER['HTTPS'] !== 'off')
        || ((int)($_SERVER['SERVER_PORT'] ?? 0) === 443)
        || (strtolower((string)($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '')) === 'https');

    session_set_cookie_params([
        'lifetime' => 0,
        'path' => '/',
        'secure' => $isHttps,
        'httponly' => true,
        'samesite' => 'Lax',
    ]);

    ini_set('session.use_strict_mode', '1');
    ini_set('session.use_only_cookies', '1');
    ini_set('session.cookie_httponly', '1');
    session_start();
}

function nitg_csrf_token(): string
{
    nitg_start_session();
    if (empty($_SESSION['csrf_token'])) {
        $_SESSION['csrf_token'] = bin2hex(random_bytes(32));
    }
    return (string)$_SESSION['csrf_token'];
}

function nitg_validate_csrf_from_post(): bool
{
    nitg_start_session();
    $token = (string)($_POST['csrf_token'] ?? '');
    $stored = (string)($_SESSION['csrf_token'] ?? '');
    return $token !== '' && $stored !== '' && hash_equals($stored, $token);
}

function nitg_require_post_csrf(): void
{
    if ($_SERVER['REQUEST_METHOD'] !== 'POST') {
        return;
    }

    if (!nitg_validate_csrf_from_post()) {
        if (nitg_is_api_request()) {
            nitg_json_response([
                'ok' => false,
                'error' => 'invalid_csrf',
                'message' => 'Invalid CSRF token.',
            ], 419);
        }

        http_response_code(419);
        echo 'Invalid CSRF token.';
        exit;
    }
}

function nitg_public_key_base64(): ?string
{
    if (!is_file(NITG_PUBLIC_KEY_PATH)) {
        return null;
    }
    $pub = trim((string)@file_get_contents(NITG_PUBLIC_KEY_PATH));
    if ($pub === '') {
        return null;
    }
    if (str_starts_with($pub, 'base64:')) {
        return substr($pub, 7);
    }
    return base64_encode($pub);
}
