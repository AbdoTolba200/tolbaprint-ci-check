<?php

declare(strict_types=1);

const NITG_SESSION_TIMEOUT_SECONDS = 28800;
const NITG_LOGIN_MAX_ATTEMPTS = 5;
const NITG_LOGIN_LOCK_MINUTES = 15;

function nitg_flash_set(string $type, string $message): void
{
    nitg_start_session();
    $_SESSION['flash'] = [
        'type' => $type,
        'message' => $message,
    ];
}

function nitg_flash_get(): ?array
{
    nitg_start_session();
    $flash = $_SESSION['flash'] ?? null;
    unset($_SESSION['flash']);
    return is_array($flash) ? $flash : null;
}

function nitg_login_attempts_table_ready(): bool
{
    static $ready = null;
    if ($ready !== null) {
        return $ready;
    }

    try {
        $pdo = nitg_db();
        $stmt = $pdo->query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'developer_login_attempts' LIMIT 1");
        $ready = (bool)($stmt && $stmt->fetchColumn());
    } catch (Throwable $e) {
        $ready = false;
    }

    return $ready;
}

function nitg_login_attempt_ip(): string
{
    return trim((string)($_SERVER['REMOTE_ADDR'] ?? 'unknown'));
}

function nitg_get_login_attempt_row(string $username, string $ipAddress): ?array
{
    if (!nitg_login_attempts_table_ready()) {
        return null;
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM developer_login_attempts WHERE username = :username AND ip_address = :ip_address LIMIT 1');
    $stmt->execute([
        ':username' => $username,
        ':ip_address' => $ipAddress,
    ]);

    $row = $stmt->fetch();
    return $row ?: null;
}

function nitg_login_locked_until(string $username, string $ipAddress): ?string
{
    $row = nitg_get_login_attempt_row($username, $ipAddress);
    if (!$row) {
        return null;
    }

    $lockedUntil = trim((string)($row['locked_until'] ?? ''));
    if ($lockedUntil === '') {
        return null;
    }

    $ts = strtotime($lockedUntil);
    if ($ts === false || $ts <= time()) {
        return null;
    }

    return $lockedUntil;
}

function nitg_record_login_failure(string $username, string $ipAddress): void
{
    if (!nitg_login_attempts_table_ready()) {
        return;
    }

    $pdo = nitg_db();
    $row = nitg_get_login_attempt_row($username, $ipAddress);
    $now = nitg_now_db();

    if (!$row) {
        $stmt = $pdo->prepare('INSERT INTO developer_login_attempts (username, ip_address, failed_count, first_failed_at, last_failed_at, locked_until, created_at, updated_at) VALUES (:username, :ip_address, :failed_count, :first_failed_at, :last_failed_at, :locked_until, :created_at, :updated_at)');
        $stmt->execute([
            ':username' => $username,
            ':ip_address' => $ipAddress,
            ':failed_count' => 1,
            ':first_failed_at' => $now,
            ':last_failed_at' => $now,
            ':locked_until' => null,
            ':created_at' => $now,
            ':updated_at' => $now,
        ]);
        return;
    }

    $failed = (int)($row['failed_count'] ?? 0) + 1;
    $lockedUntil = null;
    if ($failed >= NITG_LOGIN_MAX_ATTEMPTS) {
        $lockedUntilTs = time() + (NITG_LOGIN_LOCK_MINUTES * 60);
        $lockedUntil = gmdate('Y-m-d H:i:s', $lockedUntilTs);
    }

    $update = $pdo->prepare('UPDATE developer_login_attempts SET failed_count = :failed_count, last_failed_at = :last_failed_at, locked_until = :locked_until, updated_at = :updated_at WHERE id = :id');
    $update->execute([
        ':failed_count' => $failed,
        ':last_failed_at' => $now,
        ':locked_until' => $lockedUntil,
        ':updated_at' => $now,
        ':id' => (int)$row['id'],
    ]);
}

function nitg_clear_login_attempts(string $username, string $ipAddress): void
{
    if (!nitg_login_attempts_table_ready()) {
        return;
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('DELETE FROM developer_login_attempts WHERE username = :username AND ip_address = :ip_address');
    $stmt->execute([
        ':username' => $username,
        ':ip_address' => $ipAddress,
    ]);
}

function nitg_current_user(): ?array
{
    nitg_start_session();

    $lastSeen = (int)($_SESSION['dev_last_seen_ts'] ?? 0);
    $sessionTimeout = (int)($_SESSION['dev_session_timeout'] ?? NITG_SESSION_TIMEOUT_SECONDS);
    if ($sessionTimeout < 300) {
        $sessionTimeout = 300;
    }

    if ($lastSeen > 0 && (time() - $lastSeen) > $sessionTimeout) {
        nitg_logout_user();
        return null;
    }

    $userId = (int)($_SESSION['dev_user_id'] ?? 0);
    if ($userId <= 0) {
        return null;
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT id, username, is_active, last_login_at FROM developer_users WHERE id = :id LIMIT 1');
    $stmt->execute([':id' => $userId]);
    $row = $stmt->fetch();

    if (!$row || (int)$row['is_active'] !== 1) {
        unset($_SESSION['dev_user_id'], $_SESSION['dev_username'], $_SESSION['dev_last_seen_ts']);
        return null;
    }

    $_SESSION['dev_last_seen_ts'] = time();

    return $row;
}

function nitg_require_login_user(): array
{
    $user = nitg_current_user();
    if (!$user) {
        nitg_redirect('/login');
    }
    return $user;
}

function nitg_try_login_result(string $username, string $password): array
{
    $username = trim($username);
    if ($username === '' || $password === '') {
        return [
            'ok' => false,
            'error' => 'missing_credentials',
            'message' => 'Username and password are required.',
        ];
    }

    $ipAddress = nitg_login_attempt_ip();
    $lockedUntil = nitg_login_locked_until($username, $ipAddress);
    if ($lockedUntil !== null) {
        return [
            'ok' => false,
            'error' => 'locked',
            'message' => 'Too many failed attempts. Try again after ' . $lockedUntil . ' UTC.',
        ];
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT id, username, password_hash, is_active FROM developer_users WHERE username = :username LIMIT 1');
    $stmt->execute([':username' => $username]);
    $row = $stmt->fetch();

    if (!$row || (int)$row['is_active'] !== 1) {
        nitg_record_login_failure($username, $ipAddress);
        return [
            'ok' => false,
            'error' => 'invalid_credentials',
            'message' => 'Invalid credentials.',
        ];
    }

    if (!password_verify($password, (string)$row['password_hash'])) {
        nitg_record_login_failure($username, $ipAddress);
        return [
            'ok' => false,
            'error' => 'invalid_credentials',
            'message' => 'Invalid credentials.',
        ];
    }

    nitg_clear_login_attempts($username, $ipAddress);

    nitg_start_session();
    session_regenerate_id(true);
    $_SESSION['dev_user_id'] = (int)$row['id'];
    $_SESSION['dev_username'] = (string)$row['username'];
    $_SESSION['dev_last_seen_ts'] = time();

    $update = $pdo->prepare('UPDATE developer_users SET last_login_at = :last_login_at, updated_at = :updated_at WHERE id = :id');
    $now = nitg_now_db();
    $update->execute([
        ':last_login_at' => $now,
        ':updated_at' => $now,
        ':id' => (int)$row['id'],
    ]);

    return [
        'ok' => true,
        'error' => null,
        'message' => 'Login successful.',
        'user_id' => (int)$row['id'],
    ];
}

function nitg_try_login(string $username, string $password): bool
{
    $result = nitg_try_login_result($username, $password);
    return !empty($result['ok']);
}

function nitg_change_password(int $userId, string $currentPassword, string $newPassword): array
{
    if ($userId <= 0) {
        return ['ok' => false, 'error' => 'Invalid user session.'];
    }

    $currentPassword = trim($currentPassword);
    if ($currentPassword === '' || $newPassword === '') {
        return ['ok' => false, 'error' => 'Current and new passwords are required.'];
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT id, password_hash, is_active FROM developer_users WHERE id = :id LIMIT 1');
    $stmt->execute([':id' => $userId]);
    $row = $stmt->fetch();

    if (!$row || (int)$row['is_active'] !== 1) {
        return ['ok' => false, 'error' => 'User not found or inactive.'];
    }

    if (!password_verify($currentPassword, (string)$row['password_hash'])) {
        return ['ok' => false, 'error' => 'Current password is incorrect.'];
    }

    $newHash = password_hash($newPassword, PASSWORD_DEFAULT);
    if (!is_string($newHash) || $newHash === '') {
        return ['ok' => false, 'error' => 'Failed to hash the new password.'];
    }

    $update = $pdo->prepare('UPDATE developer_users SET password_hash = :password_hash, updated_at = :updated_at WHERE id = :id');
    $update->execute([
        ':password_hash' => $newHash,
        ':updated_at' => nitg_now_db(),
        ':id' => $userId,
    ]);

    return ['ok' => true, 'error' => null];
}

function nitg_logout_user(): void
{
    nitg_start_session();
    $_SESSION = [];
    if (ini_get('session.use_cookies')) {
        $params = session_get_cookie_params();
        setcookie(session_name(), '', [
            'expires' => time() - 3600,
            'path' => $params['path'] ?? '/',
            'domain' => $params['domain'] ?? '',
            'secure' => !empty($params['secure']),
            'httponly' => !empty($params['httponly']),
            'samesite' => $params['samesite'] ?? 'Lax',
        ]);
    }
    session_destroy();
}
