<?php

declare(strict_types=1);

function nitg_v2_now_ts(): int
{
    return time();
}

function nitg_v2_query(string $key, string $default = ''): string
{
    return trim((string)($_GET[$key] ?? $default));
}

function nitg_v2_post(string $key, string $default = ''): string
{
    return trim((string)($_POST[$key] ?? $default));
}

function nitg_v2_license_api_summary(array $license): array
{
    $row = $license;
    $row['effective_status'] = nitg_effective_license_status($row);
    $row['policy'] = nitg_license_policy_from_row($row);
    if (!empty($row['policy']['system_disabled']) && $row['effective_status'] === 'active') {
        $row['effective_status'] = 'suspended';
    }
    $row['remaining_days'] = nitg_days_remaining((string)($row['expires_at'] ?? ''));
    $row['modules_map'] = nitg_fetch_license_modules((int)($row['id'] ?? 0));
    $row = nitg_v2_apply_online_status($row, 'last_seen_at');

    return [
        'license_id' => (string)($row['license_id'] ?? ''),
        'effective_status' => (string)($row['effective_status'] ?? 'active'),
        'valid_from' => (string)($row['valid_from'] ?? ''),
        'expires_at' => (string)($row['expires_at'] ?? ''),
        'remaining_days' => $row['remaining_days'],
        'max_students' => (int)($row['max_students'] ?? 0),
        'max_users' => (int)($row['max_users'] ?? 0),
        'max_branches' => (int)($row['max_branches'] ?? 0),
        'modules_map' => (array)($row['modules_map'] ?? []),
        'policy' => (array)($row['policy'] ?? []),
        'online_status' => (string)($row['online_status'] ?? 'offline'),
        'last_seen_at' => (string)($row['last_seen_at'] ?? ''),
    ];
}

function nitg_v2_status_meta(?string $lastSeenAt): array
{
    $lastSeenAt = trim((string)$lastSeenAt);
    if ($lastSeenAt === '') {
        return [
            'status' => 'offline',
            'age_seconds' => null,
            'badge_class' => 'status-offline',
        ];
    }

    $ts = strtotime($lastSeenAt);
    if ($ts === false) {
        return [
            'status' => 'offline',
            'age_seconds' => null,
            'badge_class' => 'status-offline',
        ];
    }

    $age = max(0, nitg_v2_now_ts() - $ts);
    if ($age <= 300) {
        return [
            'status' => 'online',
            'age_seconds' => $age,
            'badge_class' => 'status-online',
        ];
    }

    if ($age <= 1800) {
        return [
            'status' => 'recent',
            'age_seconds' => $age,
            'badge_class' => 'status-recent',
        ];
    }

    return [
        'status' => 'offline',
        'age_seconds' => $age,
        'badge_class' => 'status-offline',
    ];
}

function nitg_v2_apply_online_status(array $row, string $lastSeenField = 'last_seen_at'): array
{
    $meta = nitg_v2_status_meta((string)($row[$lastSeenField] ?? ''));
    $row['online_status'] = $meta['status'];
    $row['online_age_seconds'] = $meta['age_seconds'];
    $row['online_badge_class'] = $meta['badge_class'];

    return $row;
}

function nitg_v2_filter_live_by_status(array $rows, string $filter): array
{
    $filter = trim($filter);
    if ($filter === '' || $filter === 'all') {
        return $rows;
    }

    $allowed = ['online', 'recent', 'offline'];
    if (!in_array($filter, $allowed, true)) {
        return $rows;
    }

    return array_values(array_filter($rows, static function (array $row) use ($filter): bool {
        return (string)($row['online_status'] ?? '') === $filter;
    }));
}

function nitg_v2_fetch_live_appliances(array $filters = []): array
{
    $pdo = nitg_db();

    $sql = "SELECT hb.id,
                   hb.license_id,
                   hb.activation_id,
                   hb.installation_id,
                   hb.hardware_fingerprint,
                   hb.app_version,
                   hb.hostname,
                   hb.machine_type,
                   hb.status,
                   hb.created_at AS last_seen_at,
                   hb.request_ip,
                   hb.clone_alert,
                   hb.response_json,
                   l.license_id AS public_license_id,
                   l.customer_name,
                   l.school_name,
                   l.expires_at,
                   l.status AS license_status,
                   l.suspended_at,
                   l.revoked_at,
                   a.activation_id AS activation_public_id
            FROM heartbeat_logs hb
            LEFT JOIN licenses l ON l.id = hb.license_id
            LEFT JOIN activations a ON a.license_id = hb.license_id
            WHERE hb.id IN (
                SELECT MAX(hb2.id)
                FROM heartbeat_logs hb2
                GROUP BY COALESCE(hb2.license_id, 0), hb2.installation_id, hb2.hardware_fingerprint
            )
            ORDER BY hb.created_at DESC
            LIMIT 600";

    $rows = $pdo->query($sql)->fetchAll();
    if (!$rows) {
        return [];
    }

    $search = strtolower(trim((string)($filters['search'] ?? '')));

    $out = [];
    foreach ($rows as $row) {
        $row = nitg_v2_apply_online_status($row, 'last_seen_at');
        $row['hardware_fingerprint_short'] = nitg_shorten((string)($row['hardware_fingerprint'] ?? ''), 24);
        $row['clone_blocked'] = (strtolower(trim((string)($row['status'] ?? ''))) === 'clone_blocked');
        $row['clone_warning'] = ((int)($row['clone_alert'] ?? 0) === 1) || !empty($row['clone_blocked']);
        $row['effective_license_status'] = nitg_effective_license_status($row);

        if ($search !== '') {
            $hay = strtolower(implode(' ', [
                (string)($row['public_license_id'] ?? ''),
                (string)($row['activation_public_id'] ?? ''),
                (string)($row['customer_name'] ?? ''),
                (string)($row['school_name'] ?? ''),
                (string)($row['hostname'] ?? ''),
                (string)($row['request_ip'] ?? ''),
                (string)($row['installation_id'] ?? ''),
            ]));
            if (!str_contains($hay, $search)) {
                continue;
            }
        }

        $out[] = $row;
    }

    return nitg_v2_filter_live_by_status($out, (string)($filters['online_filter'] ?? 'all'));
}

function nitg_v2_online_counters(array $liveRows): array
{
    $counters = [
        'online' => 0,
        'recent' => 0,
        'offline' => 0,
    ];

    foreach ($liveRows as $row) {
        $status = (string)($row['online_status'] ?? 'offline');
        if (array_key_exists($status, $counters)) {
            $counters[$status]++;
        }
    }

    return $counters;
}

function nitg_v2_fetch_latest_requests(int $limit = 10): array
{
    $limit = max(1, min(200, $limit));
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT request_id, product_code, app_version, hostname, machine_type, status, created_at, request_ip FROM activation_requests ORDER BY id DESC LIMIT :limit');
    $stmt->bindValue(':limit', $limit, PDO::PARAM_INT);
    $stmt->execute();
    return $stmt->fetchAll();
}

function nitg_v2_fetch_latest_heartbeats(int $limit = 10): array
{
    $limit = max(1, min(500, $limit));
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT hb.id, hb.created_at, hb.status, hb.request_ip, hb.hostname, hb.app_version, hb.activation_id, hb.clone_alert, l.license_id AS public_license_id, l.customer_name, l.school_name
        FROM heartbeat_logs hb
        LEFT JOIN licenses l ON l.id = hb.license_id
        ORDER BY hb.id DESC
        LIMIT :limit');
    $stmt->bindValue(':limit', $limit, PDO::PARAM_INT);
    $stmt->execute();
    return $stmt->fetchAll();
}

function nitg_v2_fetch_dashboard_home_data(): array
{
    $kpis = nitg_dashboard_kpis();
    $live = nitg_v2_fetch_live_appliances(['online_filter' => 'all']);
    $online = nitg_v2_online_counters($live);

    return [
        'kpis' => $kpis,
        'online' => $online,
        'latest_requests' => nitg_v2_fetch_latest_requests(10),
        'latest_heartbeats' => nitg_v2_fetch_latest_heartbeats(10),
        'latest_events' => nitg_fetch_recent_events(10),
    ];
}

function nitg_v2_fetch_pending_page_data(array $filters = []): array
{
    $rows = nitg_fetch_pending_requests($filters);
    foreach ($rows as &$row) {
        $row['hardware_fingerprint_short'] = nitg_shorten((string)($row['hardware_fingerprint'] ?? ''), 24);
    }
    unset($row);

    return [
        'rows' => $rows,
        'customers' => nitg_fetch_customers([]),
    ];
}


function nitg_v2_fetch_clone_alerts_page_data(string $licenseId = ''): array
{
    if (!function_exists('nitg_fetch_clone_alert_rows')) {
        return [];
    }

    $rows = nitg_fetch_clone_alert_rows(400);
    if ($licenseId === '') {
        return $rows;
    }

    $licenseId = trim($licenseId);
    return array_values(array_filter($rows, static function (array $row) use ($licenseId): bool {
        return trim((string)($row['license_id'] ?? '')) === $licenseId;
    }));
}

function nitg_v2_fetch_trusted_device_info(int $licenseDbId): ?array
{
    if ($licenseDbId <= 0 || !function_exists('nitg_sqlite_table_exists') || !nitg_sqlite_table_exists('activation_trust_registry')) {
        return null;
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM activation_trust_registry WHERE license_id = :license_id LIMIT 1');
    $stmt->execute([':license_id' => $licenseDbId]);
    $row = $stmt->fetch();

    return $row ?: null;
}

function nitg_v2_fetch_licenses_page_data(array $filters = []): array
{
    $rows = nitg_fetch_approved_licenses($filters);
    foreach ($rows as &$row) {
        $row = nitg_v2_apply_online_status($row, 'last_seen_at');
    }
    unset($row);

    $onlineFilter = trim((string)($filters['online_status'] ?? 'all'));
    if ($onlineFilter !== '' && $onlineFilter !== 'all') {
        $rows = array_values(array_filter($rows, static function (array $row) use ($onlineFilter): bool {
            return (string)($row['online_status'] ?? '') === $onlineFilter;
        }));
    }

    return [
        'rows' => $rows,
        'pending_requests' => nitg_pending_request_options(),
    ];
}

function nitg_v2_fetch_license_details_page_data(string $licenseId): ?array
{
    $license = nitg_fetch_license_details($licenseId);
    if (!$license) {
        return null;
    }

    $license = nitg_v2_apply_online_status($license, 'last_seen_at');

    $request = null;
    if (!empty($license['request_id'])) {
        $request = nitg_get_request_by_request_id((string)$license['request_id']);
    }

    $metadata = [];
    if ($request && !empty($request['metadata_json'])) {
        $metadata = nitg_json_decode_array((string)$request['metadata_json']);
    }

    $trustedDevice = nitg_v2_fetch_trusted_device_info((int)($license['id'] ?? 0));
    $cloneAlerts = nitg_v2_fetch_clone_alerts_page_data((string)($license['license_id'] ?? ''));

    return [
        'license' => $license,
        'request' => $request,
        'metadata' => $metadata,
        'pending_requests' => nitg_pending_request_options(),
        'trusted_device' => $trustedDevice,
        'clone_alerts' => $cloneAlerts,
    ];
}

function nitg_v2_fetch_heartbeats_page_data(array $filters = []): array
{
    $pdo = nitg_db();

    $where = ['1=1'];
    $params = [];

    $licenseId = trim((string)($filters['license_id'] ?? ''));
    if ($licenseId !== '') {
        $where[] = '(l.license_id LIKE :license_id OR hb.license_id = :license_db_id)';
        $params[':license_id'] = '%' . $licenseId . '%';
        $params[':license_db_id'] = ctype_digit($licenseId) ? (int)$licenseId : -1;
    }

    $customer = trim((string)($filters['customer'] ?? ''));
    if ($customer !== '') {
        $where[] = '(l.customer_name LIKE :customer OR l.school_name LIKE :customer)';
        $params[':customer'] = '%' . $customer . '%';
    }

    $ip = trim((string)($filters['ip'] ?? ''));
    if ($ip !== '') {
        $where[] = 'hb.request_ip LIKE :ip';
        $params[':ip'] = '%' . $ip . '%';
    }

    $status = trim((string)($filters['status'] ?? ''));
    if ($status !== '') {
        $where[] = 'hb.status = :status';
        $params[':status'] = $status;
    }

    $dateFrom = nitg_parse_date_filter((string)($filters['date_from'] ?? ''), false);
    if ($dateFrom) {
        $where[] = 'hb.created_at >= :date_from';
        $params[':date_from'] = $dateFrom;
    }

    $dateTo = nitg_parse_date_filter((string)($filters['date_to'] ?? ''), true);
    if ($dateTo) {
        $where[] = 'hb.created_at <= :date_to';
        $params[':date_to'] = $dateTo;
    }

    $cloneOnly = trim((string)($filters['clone_only'] ?? ''));
    if ($cloneOnly === '1') {
        $where[] = 'hb.clone_alert = 1';
    }

    $sql = 'SELECT hb.id,
                   hb.created_at,
                   hb.status,
                   hb.activation_id,
                   hb.request_ip,
                   hb.app_version,
                   hb.hardware_fingerprint,
                   hb.hostname,
                   hb.machine_type,
                   hb.clone_alert,
                   hb.response_json,
                   l.license_id AS public_license_id,
                   l.customer_name,
                   l.school_name
            FROM heartbeat_logs hb
            LEFT JOIN licenses l ON l.id = hb.license_id
            WHERE ' . implode(' AND ', $where) . '
            ORDER BY hb.id DESC
            LIMIT 700';

    $stmt = $pdo->prepare($sql);
    foreach ($params as $k => $v) {
        if ($k === ':license_db_id') {
            $stmt->bindValue($k, $v, PDO::PARAM_INT);
        } else {
            $stmt->bindValue($k, $v, PDO::PARAM_STR);
        }
    }
    $stmt->execute();

    $rows = $stmt->fetchAll();
    foreach ($rows as &$row) {
        $row['hardware_fingerprint_short'] = nitg_shorten((string)($row['hardware_fingerprint'] ?? ''), 24);
    }
    unset($row);

    return $rows;
}

function nitg_v2_fetch_events_page_data(array $filters = []): array
{
    $rows = nitg_fetch_events($filters);
    foreach ($rows as &$row) {
        $payload = nitg_json_decode_array((string)($row['event_payload_json'] ?? ''));
        $row['payload_ip'] = (string)($payload['request_ip'] ?? $payload['ip'] ?? '');
        $row['activation_id'] = (string)($payload['activation_id'] ?? $payload['new_activation_id'] ?? '');
    }
    unset($row);

    return $rows;
}

function nitg_v2_fetch_customers_page_data(array $filters = []): array
{
    return nitg_fetch_customers($filters);
}

function nitg_v2_fetch_modules_page_data(array $filters = []): array
{
    if (!function_exists('nitg_policy_fetch_modules_catalog')) {
        return [];
    }

    return nitg_policy_fetch_modules_catalog($filters);
}

function nitg_v2_fetch_pages_page_data(array $filters = []): array
{
    if (!function_exists('nitg_policy_fetch_pages_catalog')) {
        return [];
    }

    return nitg_policy_fetch_pages_catalog($filters);
}

function nitg_v2_fetch_license_control_page_data(string $licenseId): ?array
{
    if (!function_exists('nitg_policy_fetch_license_control_dataset')) {
        return null;
    }

    return nitg_policy_fetch_license_control_dataset($licenseId);
}

function nitg_v2_fetch_license_server_migration_page_data(array $filters = []): array
{
    $rows = [];
    if (function_exists('nitg_policy_fetch_license_server_migrations')) {
        $rows = nitg_policy_fetch_license_server_migrations($filters);
    }

    return [
        'rows' => $rows,
        'default_url' => function_exists('nitg_policy_default_server_url') ? nitg_policy_default_server_url() : 'http://192.192.50.37',
        'customers' => nitg_fetch_customers([]),
    ];
}

function nitg_v2_csrf_validate_from_payload(array $payload): bool
{
    nitg_start_session();

    $posted = trim((string)($payload['csrf_token'] ?? ''));
    if ($posted === '') {
        $posted = trim((string)($_SERVER['HTTP_X_CSRF_TOKEN'] ?? $_SERVER['HTTP_X_XSRF_TOKEN'] ?? ''));
    }

    $stored = trim((string)($_SESSION['csrf_token'] ?? ''));
    if ($posted === '' || $stored === '') {
        return false;
    }

    return hash_equals($stored, $posted);
}

function nitg_v2_real_module_codes(): array
{
    $keys = [];

    if (function_exists('nitg_policy_fetch_modules_catalog')) {
        try {
            foreach (nitg_policy_fetch_modules_catalog([]) as $row) {
                $moduleKey = trim((string)($row['module_key'] ?? ''));
                if ($moduleKey !== '') {
                    $keys[$moduleKey] = true;
                }
            }
        } catch (Throwable $e) {
            // fallback below
        }
    }

    if (empty($keys)) {
        foreach (nitg_module_codes() as $moduleKey) {
            $moduleKey = trim((string)$moduleKey);
            if ($moduleKey !== '') {
                $keys[$moduleKey] = true;
            }
        }
    }

    return array_keys($keys);
}

function nitg_v2_prepare_modules_payload(array $modulesPost): array
{
    $normalized = [];
    foreach (nitg_v2_real_module_codes() as $moduleCode) {
        $normalized[$moduleCode] = isset($modulesPost[$moduleCode]) ? 1 : 0;
    }
    return $normalized;
}

function nitg_v2_change_customer(array $payload, int $userId): void
{
    $customerId = (int)($payload['customer_id'] ?? 0);
    $customerName = trim((string)($payload['customer_name'] ?? ''));
    $schoolName = trim((string)($payload['school_name'] ?? ''));
    $phone = trim((string)($payload['phone'] ?? ''));
    $email = trim((string)($payload['email'] ?? ''));
    $notes = trim((string)($payload['notes'] ?? ''));

    if ($customerName === '' || $schoolName === '') {
        throw new RuntimeException('customer_name and school_name are required.');
    }

    if ($customerId > 0) {
        $pdo = nitg_db();
        $stmt = $pdo->prepare('UPDATE customers SET customer_name = :customer_name, school_name = :school_name, phone = :phone, email = :email, notes = :notes, is_active = :is_active, updated_at = :updated_at WHERE id = :id');
        $stmt->execute([
            ':customer_name' => $customerName,
            ':school_name' => $schoolName,
            ':phone' => $phone !== '' ? $phone : null,
            ':email' => $email !== '' ? $email : null,
            ':notes' => $notes !== '' ? $notes : null,
            ':is_active' => ((int)($payload['is_active'] ?? 1) === 1) ? 1 : 0,
            ':updated_at' => nitg_now_db(),
            ':id' => $customerId,
        ]);

        nitg_record_event(null, null, 'customer_updated', 'Customer updated from Dashboard V2.', ['customer_id' => $customerId], 'developer', $userId);
        return;
    }

    $newId = nitg_upsert_customer($customerName, $schoolName, $phone, $email, $notes);
    nitg_record_event(null, null, 'customer_created', 'Customer created from Dashboard V2.', ['customer_id' => $newId], 'developer', $userId);
}

function nitg_v2_action_response(bool $ok, string $message, array $extra = []): array
{
    return array_merge([
        'success' => $ok,
        'ok' => $ok,
        'message' => $message,
        'csrf_token' => nitg_csrf_token(),
    ], $extra);
}

function nitg_v2_handle_action(array $payload, array $user): array
{
    $action = trim((string)($payload['action'] ?? ''));
    $userId = (int)($user['id'] ?? 0);
    if ($userId <= 0) {
        throw new RuntimeException('Invalid user session.');
    }

    if (!nitg_v2_csrf_validate_from_payload($payload)) {
        throw new RuntimeException('Invalid CSRF token.');
    }

    if ($action === 'approve_request') {
        $requestId = trim((string)($payload['request_id'] ?? ''));
        $input = [
            'customer_name' => (string)($payload['customer_name'] ?? ''),
            'school_name' => (string)($payload['school_name'] ?? ''),
            'license_duration' => (string)($payload['license_duration'] ?? ''),
            'valid_from' => (string)($payload['valid_from'] ?? ''),
            'expires_at' => (string)($payload['expires_at'] ?? ''),
            'edition' => (string)($payload['edition'] ?? ''),
            'max_students' => (string)($payload['max_students'] ?? '0'),
            'max_users' => (string)($payload['max_users'] ?? '0'),
            'max_branches' => (string)($payload['max_branches'] ?? '0'),
            'duration_shortcut' => (string)($payload['duration_shortcut'] ?? 'custom'),
            'modules' => nitg_v2_prepare_modules_payload(is_array($payload['modules'] ?? null) ? $payload['modules'] : []),
            'notes' => (string)($payload['notes'] ?? ''),
            'customer_phone' => (string)($payload['customer_phone'] ?? ''),
            'customer_email' => (string)($payload['customer_email'] ?? ''),
        ];

        $result = nitg_dashboard_approve_request($requestId, $userId, $input);
        return nitg_v2_action_response(true, 'Request approved successfully.', [
            'request_id' => $requestId,
            'license_id' => (string)($result['license']['license_id'] ?? ''),
            'reused_existing' => !empty($result['reused_existing']),
        ]);
    }

    if ($action === 'reject_request') {
        $requestId = trim((string)($payload['request_id'] ?? ''));
        $reason = trim((string)($payload['rejection_reason'] ?? ''));
        nitg_dashboard_reject_request($requestId, $userId, $reason);
        return nitg_v2_action_response(true, 'Request rejected successfully.', ['request_id' => $requestId]);
    }


    if ($action === 'renew_license') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $updated = nitg_dashboard_renew_license($licenseId, $userId, [
            'new_expires_at' => (string)($payload['new_expires_at'] ?? ''),
            'notes' => (string)($payload['notes'] ?? ''),
        ]);
        return nitg_v2_action_response(true, 'License renewed successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'edit_modules') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $updated = nitg_dashboard_update_license_modules(
            $licenseId,
            $userId,
            nitg_v2_prepare_modules_payload(is_array($payload['modules'] ?? null) ? $payload['modules'] : []),
            (string)($payload['notes'] ?? '')
        );
        return nitg_v2_action_response(true, 'License modules updated successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'edit_limits') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $updated = nitg_dashboard_update_license_limits(
            $licenseId,
            $userId,
            (int)($payload['max_students'] ?? 0),
            (int)($payload['max_users'] ?? 0),
            (int)($payload['max_branches'] ?? 0),
            (string)($payload['notes'] ?? '')
        );
        return nitg_v2_action_response(true, 'License limits updated successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'update_license_policy') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $disabledPages = is_array($payload['disabled_pages'] ?? null) ? $payload['disabled_pages'] : [];
        $updated = nitg_dashboard_update_license_policy($licenseId, $userId, [
            'system_disabled' => ((int)($payload['system_disabled'] ?? 0) === 1),
            'system_disabled_reason' => (string)($payload['system_disabled_reason'] ?? ''),
            'disabled_pages' => $disabledPages,
        ]);

        return nitg_v2_action_response(true, 'License policy updated successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'apply_customer_policy') {
        $customerId = (int)($payload['customer_id'] ?? 0);
        $disabledPages = is_array($payload['disabled_pages'] ?? null) ? $payload['disabled_pages'] : [];

        $result = nitg_dashboard_apply_customer_policy($customerId, $userId, [
            'system_disabled' => ((int)($payload['system_disabled'] ?? 0) === 1),
            'system_disabled_reason' => (string)($payload['system_disabled_reason'] ?? ''),
            'disabled_pages' => $disabledPages,
        ]);

        return nitg_v2_action_response(true, 'Customer policy applied to licenses.', [
            'customer_id' => $customerId,
            'updated_count' => (int)($result['updated_count'] ?? 0),
        ]);
    }

    if ($action === 'suspend_license') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $updated = nitg_dashboard_suspend_license($licenseId, $userId, (string)($payload['reason'] ?? ''));
        return nitg_v2_action_response(true, 'License suspended successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'revoke_license') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $updated = nitg_dashboard_revoke_license($licenseId, $userId, (string)($payload['reason'] ?? ''));
        return nitg_v2_action_response(true, 'License revoked successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'reissue_license') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        $updated = nitg_dashboard_reissue_license($licenseId, $userId, [
            'pending_request_id' => (string)($payload['pending_request_id'] ?? ''),
            'reason' => (string)($payload['reason'] ?? ''),
        ]);
        return nitg_v2_action_response(true, 'License reissued successfully.', [
            'license_id' => $licenseId,
            'license' => nitg_v2_license_api_summary($updated),
        ]);
    }

    if ($action === 'import_inventory') {
        $dir = trim((string)($payload['inventory_dir'] ?? ''));
        if ($dir === '') {
            $dir = function_exists('nitg_policy_default_inventory_dir')
                ? nitg_policy_default_inventory_dir()
                : '/opt/nitg-license-server/imported_inventory';
        }

        if (!function_exists('nitg_policy_import_inventory_from_files')) {
            throw new RuntimeException('Policy inventory service is not available.');
        }

        $importResult = nitg_policy_import_inventory_from_files($dir);
        $counts = function_exists('nitg_policy_catalog_counts') ? nitg_policy_catalog_counts() : ['modules' => 0, 'pages' => 0];

        return nitg_v2_action_response(true, 'Inventory imported successfully.', [
            'data' => [
                'directory' => $dir,
                'inventory_version' => (string)($importResult['inventory_version'] ?? ''),
                'imported_modules' => (int)($importResult['imported_modules'] ?? 0),
                'imported_pages' => (int)($importResult['imported_pages'] ?? 0),
                'catalog_modules_total' => (int)($counts['modules'] ?? 0),
                'catalog_pages_total' => (int)($counts['pages'] ?? 0),
            ],
        ]);
    }

    if ($action === 'save_license_control') {
        $licenseId = trim((string)($payload['license_id'] ?? ''));
        if ($licenseId === '') {
            throw new RuntimeException('license_id is required.');
        }

        if (!function_exists('nitg_policy_save_full_control')) {
            throw new RuntimeException('Policy control service is not available.');
        }

        $globalStatus = (string)($payload['global_status'] ?? 'active');
        $globalMessageAr = trim((string)($payload['developer_message_ar'] ?? ''));
        $globalMessageEn = trim((string)($payload['developer_message_en'] ?? ''));

        $modulesInput = is_array($payload['modules'] ?? null) ? $payload['modules'] : [];
        $pagesInput = is_array($payload['pages'] ?? null) ? $payload['pages'] : [];

        $hasLimitsPayload = array_key_exists('max_students', $payload)
            || array_key_exists('max_users', $payload)
            || array_key_exists('max_branches', $payload);
        if ($hasLimitsPayload) {
            $currentLicense = nitg_load_license_by_public_id($licenseId);
            if (!$currentLicense) {
                throw new RuntimeException('License not found for limits update.');
            }

            $maxStudents = array_key_exists('max_students', $payload)
                ? max(0, (int)$payload['max_students'])
                : (int)($currentLicense['max_students'] ?? 0);
            $maxUsers = array_key_exists('max_users', $payload)
                ? max(0, (int)$payload['max_users'])
                : (int)($currentLicense['max_users'] ?? 0);
            $maxBranches = array_key_exists('max_branches', $payload)
                ? max(0, (int)$payload['max_branches'])
                : (int)($currentLicense['max_branches'] ?? 0);

            nitg_dashboard_update_license_limits(
                $licenseId,
                $userId,
                $maxStudents,
                $maxUsers,
                $maxBranches,
                (string)($payload['limits_notes'] ?? 'Updated from License Control Center.')
            );
        }

        $modulesPayload = [];
        foreach ($modulesInput as $moduleKey => $row) {
            if (!is_array($row)) {
                continue;
            }
            $modulesPayload[(string)$moduleKey] = [
                'enabled' => !empty($row['enabled']),
                'developer_message_ar' => trim((string)($row['developer_message_ar'] ?? '')),
                'developer_message_en' => trim((string)($row['developer_message_en'] ?? '')),
            ];
        }

        $pagesPayload = [];
        foreach ($pagesInput as $pageKey => $row) {
            if (!is_array($row)) {
                continue;
            }
            $pagesPayload[(string)$pageKey] = [
                'enabled' => !empty($row['enabled']),
                'developer_message_ar' => trim((string)($row['developer_message_ar'] ?? '')),
                'developer_message_en' => trim((string)($row['developer_message_en'] ?? '')),
            ];
        }

        $policy = nitg_policy_save_full_control(
            $licenseId,
            $userId,
            $globalStatus,
            $globalMessageAr,
            $globalMessageEn,
            $modulesPayload,
            $pagesPayload
        );

        $license = nitg_load_license_by_public_id($licenseId);
        if ($license) {
            $payloadSigned = nitg_license_payload_from_license_row($license);
            $payloadSigned['policy'] = function_exists('nitg_policy_compact_bundle')
                ? nitg_policy_compact_bundle($policy)
                : (is_array($policy) ? $policy : []);
            $payloadSigned['issued_at'] = nitg_now_iso8601();

            nitg_dashboard_refresh_signed_payload(
                (int)$license['id'],
                $payloadSigned,
                $userId,
                'license_policy_control_saved',
                'License control center policy updated.',
                [
                    'license_id' => $licenseId,
                    'global_status' => (string)($payloadSigned['policy']['global_status'] ?? 'active'),
                    'policy_version' => (int)($payloadSigned['policy']['policy_version'] ?? 1),
                ]
            );
        }

        $updatedLicense = nitg_load_license_by_public_id($licenseId);

        return nitg_v2_action_response(true, 'License control policy saved successfully.', [
            'license_id' => $licenseId,
            'policy' => function_exists('nitg_policy_compact_bundle') ? nitg_policy_compact_bundle($policy) : $policy,
            'license' => $updatedLicense ? nitg_v2_license_api_summary($updatedLicense) : null,
        ]);
    }

    if ($action === 'save_license_server_migration') {
        if (!function_exists('nitg_policy_save_license_server_migration')) {
            throw new RuntimeException('License server migration service is not available.');
        }

        $scope = trim((string)($payload['scope'] ?? 'global'));
        $saved = nitg_policy_save_license_server_migration([
            'scope' => $scope,
            'old_url' => (string)($payload['old_url'] ?? ''),
            'new_url' => (string)($payload['new_url'] ?? ''),
            'effective_from' => (string)($payload['effective_from'] ?? ''),
            'enabled' => ((string)($payload['enabled'] ?? '1') === '1'),
            'message_ar' => (string)($payload['message_ar'] ?? ''),
            'message_en' => (string)($payload['message_en'] ?? ''),
            'license_public_id' => (string)($payload['license_public_id'] ?? ''),
            'customer_scope_key' => (string)($payload['customer_scope_key'] ?? ''),
            'disable_existing' => ((string)($payload['disable_existing'] ?? '1') === '1'),
        ], $userId);

        return nitg_v2_action_response(true, 'License Server migration policy saved successfully.', [
            'data' => $saved,
        ]);
    }

    if ($action === 'toggle_license_server_migration') {
        if (!function_exists('nitg_policy_set_license_server_migration_enabled')) {
            throw new RuntimeException('License server migration service is not available.');
        }

        $migrationId = (int)($payload['migration_id'] ?? 0);
        $enabled = ((string)($payload['enabled'] ?? '0') === '1');
        $row = nitg_policy_set_license_server_migration_enabled($migrationId, $enabled, $userId);

        return nitg_v2_action_response(true, 'Migration status updated successfully.', [
            'data' => $row,
        ]);
    }

    if ($action === 'save_customer') {
        nitg_v2_change_customer($payload, $userId);
        return nitg_v2_action_response(true, 'Customer saved successfully.');
    }

    if ($action === 'change_password') {
        $currentPassword = (string)($payload['current_password'] ?? '');
        $newPassword = (string)($payload['new_password'] ?? '');
        $confirmPassword = (string)($payload['confirm_password'] ?? '');

        if ($currentPassword === '' || $newPassword === '' || $confirmPassword === '') {
            throw new RuntimeException('All password fields are required.');
        }
        if (strlen($newPassword) < 8) {
            throw new RuntimeException('Password must be at least 8 characters.');
        }
        if ($newPassword !== $confirmPassword) {
            throw new RuntimeException('Password confirmation does not match.');
        }

        $result = nitg_change_password($userId, $currentPassword, $newPassword);
        if (empty($result['ok'])) {
            throw new RuntimeException((string)($result['error'] ?? 'Failed to update password.'));
        }

        nitg_record_event(null, null, 'password_changed', 'Developer password changed from Dashboard V2.', [
            'username' => (string)($user['username'] ?? ''),
        ], 'developer', $userId);

        return nitg_v2_action_response(true, 'Password updated successfully.');
    }

    if ($action === 'set_session_timeout') {
        nitg_start_session();
        $minutes = (int)($payload['session_timeout_minutes'] ?? 30);
        $minutes = max(5, min(240, $minutes));
        $_SESSION['dev_session_timeout'] = $minutes * 60;

        nitg_record_event(null, null, 'session_timeout_updated', 'Session timeout updated from Dashboard V2.', [
            'session_timeout_minutes' => $minutes,
        ], 'developer', $userId);

        return nitg_v2_action_response(true, 'Session timeout updated.', ['session_timeout_minutes' => $minutes]);
    }

    throw new RuntimeException('Unknown action.');
}

function nitg_v2_fetch_public_key_content(): string
{
    if (!is_file(NITG_PUBLIC_KEY_PATH)) {
        return '';
    }

    return (string)file_get_contents(NITG_PUBLIC_KEY_PATH);
}

function nitg_v2_fetch_health_data(): array
{
    $pdo = nitg_db();
    return [
        'ok' => true,
        'server_time' => nitg_now_iso8601(),
        'product' => NITG_PRODUCT_NAME,
        'db_path' => NITG_DB_PATH,
        'db_exists' => is_file(NITG_DB_PATH),
        'total_requests' => (int)$pdo->query('SELECT COUNT(*) FROM activation_requests')->fetchColumn(),
        'total_licenses' => (int)$pdo->query('SELECT COUNT(*) FROM licenses')->fetchColumn(),
        'heartbeats_24h' => (int)$pdo->query("SELECT COUNT(*) FROM heartbeat_logs WHERE created_at >= datetime('now','-1 day')")->fetchColumn(),
        'public_key_path' => NITG_PUBLIC_KEY_PATH,
        'public_key_exists' => is_file(NITG_PUBLIC_KEY_PATH),
    ];
}
