<?php

declare(strict_types=1);

function nitg_module_codes(): array
{
    $fallback = [
        'grades',
        'certificates',
        'telegram',
        'reports',
        'excel_import',
        'pdf_export',
    ];

    $keys = [];
    if (function_exists('nitg_policy_fetch_modules_catalog')) {
        try {
            foreach (nitg_policy_fetch_modules_catalog([]) as $row) {
                $moduleKey = trim((string)($row['module_key'] ?? ''));
                if ($moduleKey === '') {
                    continue;
                }

                $isBlockable = (int)($row['blockable_by_license'] ?? 0) === 1;
                if (!$isBlockable) {
                    continue;
                }

                $keys[$moduleKey] = true;
            }
        } catch (Throwable $e) {
            // fallback to legacy list
        }
    }

    if (empty($keys)) {
        foreach ($fallback as $moduleKey) {
            $keys[$moduleKey] = true;
        }
    }

    return array_keys($keys);
}

function nitg_normalize_modules(array $input): array
{
    $out = [];
    foreach (nitg_module_codes() as $module) {
        $value = $input[$module] ?? false;
        $enabled = false;
        if (is_bool($value)) {
            $enabled = $value;
        } elseif (is_numeric($value)) {
            $enabled = ((int)$value) === 1;
        } elseif (is_string($value)) {
            $enabled = in_array(strtolower(trim($value)), ['1', 'true', 'yes', 'on'], true);
        }
        $out[$module] = $enabled;
    }
    return $out;
}

function nitg_record_event(?int $licenseDbId, ?int $requestDbId, string $eventType, ?string $message, ?array $payload, string $actorType = 'system', ?int $actorId = null): void
{
    $pdo = nitg_db();
    $stmt = $pdo->prepare('INSERT INTO license_events (license_id, request_id, event_type, event_message, event_payload_json, actor_type, actor_id, created_at) VALUES (:license_id, :request_id, :event_type, :event_message, :event_payload_json, :actor_type, :actor_id, :created_at)');
    $stmt->execute([
        ':license_id' => $licenseDbId,
        ':request_id' => $requestDbId,
        ':event_type' => $eventType,
        ':event_message' => $message,
        ':event_payload_json' => $payload ? json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES) : null,
        ':actor_type' => $actorType,
        ':actor_id' => $actorId,
        ':created_at' => nitg_now_db(),
    ]);
}

function nitg_create_activation_request(array $input): array
{
    $installationId = trim((string)($input['installation_id'] ?? ''));
    $hardwareFingerprint = trim((string)($input['hardware_fingerprint'] ?? ''));
    $fingerprintVersion = trim((string)($input['fingerprint_version'] ?? 'v1'));
    $productCode = trim((string)($input['product_code'] ?? ''));

    if ($installationId === '' || $hardwareFingerprint === '' || $productCode === '') {
        throw new InvalidArgumentException('installation_id, hardware_fingerprint, and product_code are required.');
    }

    $requestId = nitg_random_id('req_');
    $now = nitg_now_db();
    $pdo = nitg_db();

    $stmt = $pdo->prepare('INSERT INTO activation_requests (request_id, installation_id, hardware_fingerprint, fingerprint_version, product_code, app_version, hostname, machine_type, metadata_json, status, created_at, updated_at, request_ip, user_agent) VALUES (:request_id, :installation_id, :hardware_fingerprint, :fingerprint_version, :product_code, :app_version, :hostname, :machine_type, :metadata_json, :status, :created_at, :updated_at, :request_ip, :user_agent)');

    $metadata = $input['metadata'] ?? null;
    if (!is_array($metadata)) {
        $metadata = ['raw' => $metadata];
    }

    $stmt->execute([
        ':request_id' => $requestId,
        ':installation_id' => $installationId,
        ':hardware_fingerprint' => $hardwareFingerprint,
        ':fingerprint_version' => $fingerprintVersion !== '' ? $fingerprintVersion : 'v1',
        ':product_code' => $productCode,
        ':app_version' => trim((string)($input['app_version'] ?? '')),
        ':hostname' => trim((string)($input['hostname'] ?? '')),
        ':machine_type' => trim((string)($input['machine_type'] ?? '')),
        ':metadata_json' => json_encode($metadata, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES),
        ':status' => 'pending',
        ':created_at' => $now,
        ':updated_at' => $now,
        ':request_ip' => trim((string)($_SERVER['REMOTE_ADDR'] ?? '')),
        ':user_agent' => trim((string)($_SERVER['HTTP_USER_AGENT'] ?? '')),
    ]);

    $id = (int)$pdo->lastInsertId();
    nitg_record_event(null, $id, 'activation_requested', 'New activation request submitted.', [
        'request_id' => $requestId,
        'installation_id' => $installationId,
        'product_code' => $productCode,
    ], 'appliance', null);

    return [
        'id' => $id,
        'request_id' => $requestId,
        'status' => 'pending',
    ];
}

function nitg_get_request_by_request_id(string $requestId): ?array
{
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM activation_requests WHERE request_id = :request_id LIMIT 1');
    $stmt->execute([':request_id' => $requestId]);
    $row = $stmt->fetch();
    return $row ?: null;
}

function nitg_get_license_by_db_id(int $licenseDbId): ?array
{
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM licenses WHERE id = :id LIMIT 1');
    $stmt->execute([':id' => $licenseDbId]);
    $row = $stmt->fetch();
    return $row ?: null;
}

function nitg_get_license_by_request_id(string $requestId): ?array
{
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM licenses WHERE request_id = :request_id LIMIT 1');
    $stmt->execute([':request_id' => $requestId]);
    $row = $stmt->fetch();
    return $row ?: null;
}

function nitg_find_license_for_request(array $request): ?array
{
    $licenseDbId = (int)($request['license_id'] ?? 0);
    if ($licenseDbId > 0) {
        $linked = nitg_get_license_by_db_id($licenseDbId);
        if ($linked) {
            return $linked;
        }
    }

    $requestId = trim((string)($request['request_id'] ?? ''));
    if ($requestId !== '') {
        $byRequest = nitg_get_license_by_request_id($requestId);
        if ($byRequest) {
            return $byRequest;
        }
    }

    $requestDbId = (int)($request['id'] ?? 0);
    if ($requestDbId > 0) {
        $pdo = nitg_db();
        $stmt = $pdo->prepare('SELECT license_id FROM activations WHERE request_id = :request_id ORDER BY id DESC LIMIT 1');
        $stmt->execute([':request_id' => $requestDbId]);
        $activationRow = $stmt->fetch();
        if ($activationRow) {
            $activationLicenseDbId = (int)($activationRow['license_id'] ?? 0);
            if ($activationLicenseDbId > 0) {
                $fromActivation = nitg_get_license_by_db_id($activationLicenseDbId);
                if ($fromActivation) {
                    return $fromActivation;
                }
            }
        }
    }

    return null;
}

function nitg_license_payload_from_license_row(array $license): array
{
    $payload = json_decode((string)($license['payload_json'] ?? ''), true);
    if (!is_array($payload)) {
        $payload = [];
    }

    if ($payload === []) {
        $payload = [
            'license_id' => (string)($license['license_id'] ?? ''),
            'request_id' => (string)($license['request_id'] ?? ''),
            'installation_id' => (string)($license['installation_id'] ?? ''),
            'hardware_fingerprint' => (string)($license['hardware_fingerprint'] ?? ''),
            'fingerprint_version' => (string)($license['fingerprint_version'] ?? 'v1'),
            'product_code' => '',
            'customer_name' => (string)($license['customer_name'] ?? ''),
            'school_name' => (string)($license['school_name'] ?? ''),
            'edition' => (string)($license['edition'] ?? ''),
            'valid_from' => (string)($license['valid_from'] ?? ''),
            'expires_at' => (string)($license['expires_at'] ?? ''),
            'duration_days' => (int)($license['duration_days'] ?? 0),
            'limits' => [
                'max_students' => (int)($license['max_students'] ?? 0),
                'max_users' => (int)($license['max_users'] ?? 0),
                'max_branches' => (int)($license['max_branches'] ?? 0),
            ],
            'modules' => nitg_get_license_modules_map((int)($license['id'] ?? 0)),
            'issued_at' => (string)($license['created_at'] ?? nitg_now_iso8601()),
        ];
    }

    if (!isset($payload['license_id']) || trim((string)$payload['license_id']) === '') {
        $payload['license_id'] = (string)($license['license_id'] ?? '');
    }
    if (!isset($payload['request_id']) || trim((string)$payload['request_id']) === '') {
        $payload['request_id'] = (string)($license['request_id'] ?? '');
    }
    if (!isset($payload['installation_id']) || trim((string)$payload['installation_id']) === '') {
        $payload['installation_id'] = (string)($license['installation_id'] ?? '');
    }
    if (!isset($payload['hardware_fingerprint']) || trim((string)$payload['hardware_fingerprint']) === '') {
        $payload['hardware_fingerprint'] = (string)($license['hardware_fingerprint'] ?? '');
    }
    if (!isset($payload['expires_at']) || trim((string)$payload['expires_at']) === '') {
        $payload['expires_at'] = (string)($license['expires_at'] ?? '');
    }

    $policy = function_exists('nitg_license_policy_from_row')
        ? nitg_license_policy_from_row($license)
        : [
            'global_status' => 'active',
            'developer_message_ar' => '',
            'developer_message_en' => '',
            'policy_version' => 1,
            'modules' => [],
            'pages' => [],
            'updated_at' => nitg_now_db(),
            'system_disabled' => false,
            'system_disabled_reason' => '',
            'disabled_pages' => [],
        ];

    $policyBundle = function_exists('nitg_policy_compact_bundle')
        ? nitg_policy_compact_bundle($policy)
        : [
            'global_status' => !empty($policy['system_disabled']) ? 'locked_by_developer' : 'active',
            'developer_message_ar' => trim((string)($policy['system_disabled_reason'] ?? '')),
            'developer_message_en' => trim((string)($policy['system_disabled_reason'] ?? '')),
            'policy_version' => (int)($policy['policy_version'] ?? 1),
            'modules' => is_array($policy['modules'] ?? null) ? $policy['modules'] : [],
            'pages' => is_array($policy['pages'] ?? null) ? $policy['pages'] : [],
            'updated_at' => trim((string)($policy['updated_at'] ?? nitg_now_db())),
        ];

    $payload['policy'] = $policyBundle;

    $globalStatus = strtolower(trim((string)($policyBundle['global_status'] ?? 'active')));
    $isSystemDisabled = in_array($globalStatus, ['suspended', 'revoked', 'maintenance', 'locked_by_developer'], true);

    $disabledPages = [];
    if (is_array($policy['disabled_pages'] ?? null) && $policy['disabled_pages'] !== []) {
        $disabledPages = array_values($policy['disabled_pages']);
    } elseif (is_array($policyBundle['pages'] ?? null)) {
        foreach ((array)$policyBundle['pages'] as $pageKey => $pagePolicy) {
            if (is_array($pagePolicy) && array_key_exists('enabled', $pagePolicy) && !$pagePolicy['enabled']) {
                $routePath = trim((string)($pagePolicy['route_path'] ?? ''));
                $disabledPages[] = $routePath !== '' ? $routePath : (string)$pageKey;
            }
        }
    }

    $payload['system_disabled'] = $isSystemDisabled;
    $payload['disabled_pages'] = array_values($disabledPages);
    $payload['global_status'] = $globalStatus;
    $payload['policy_version'] = (int)($policyBundle['policy_version'] ?? 1);

    return $payload;
}


function nitg_license_bundle_from_license_row(array $license): array
{
    $payload = null;
    $rawPayloadJson = trim((string)($license['payload_json'] ?? ''));
    if ($rawPayloadJson !== '') {
        $decodedPayload = json_decode($rawPayloadJson, true);
        if (is_array($decodedPayload)) {
            $payload = $decodedPayload;
        }
    }

    if (!is_array($payload)) {
        $payload = nitg_license_payload_from_license_row($license);
    }

    return [
        'payload' => $payload,
        'signature' => (string)($license['signature'] ?? ''),
        'key_id' => (string)($license['key_id'] ?? NITG_KEY_ID),
        'signature_algorithm' => (string)($license['signature_algorithm'] ?? NITG_SIGNATURE_ALGORITHM),
    ];
}

function nitg_sync_request_approved_state(int $requestDbId, int $licenseDbId, int $developerUserId, ?string $now = null): void
{
    $pdo = nitg_db();
    $stamp = $now ?? nitg_now_db();
    $updateRequest = $pdo->prepare('UPDATE activation_requests SET status = :status, updated_at = :updated_at, approved_at = :approved_at, approved_by = :approved_by, rejected_at = :rejected_at, rejected_by = :rejected_by, rejection_reason = :rejection_reason, license_id = :license_id WHERE id = :id');
    $updateRequest->execute([
        ':status' => 'approved',
        ':updated_at' => $stamp,
        ':approved_at' => $stamp,
        ':approved_by' => $developerUserId,
        ':rejected_at' => null,
        ':rejected_by' => null,
        ':rejection_reason' => null,
        ':license_id' => $licenseDbId,
        ':id' => $requestDbId,
    ]);
}

function nitg_ensure_activation_record(array $request, array $license, ?string $now = null): void
{
    $pdo = nitg_db();
    $stamp = $now ?? nitg_now_db();
    $requestDbId = (int)($request['id'] ?? 0);
    $licenseDbId = (int)($license['id'] ?? 0);

    if ($requestDbId <= 0 || $licenseDbId <= 0) {
        return;
    }

    $existing = $pdo->prepare('SELECT id FROM activations WHERE request_id = :request_id AND license_id = :license_id LIMIT 1');
    $existing->execute([
        ':request_id' => $requestDbId,
        ':license_id' => $licenseDbId,
    ]);
    $row = $existing->fetch();

    if ($row) {
        $update = $pdo->prepare('UPDATE activations SET status = :status, updated_at = :updated_at WHERE id = :id');
        $update->execute([
            ':status' => 'approved',
            ':updated_at' => $stamp,
            ':id' => (int)$row['id'],
        ]);
        return;
    }

    $insert = $pdo->prepare('INSERT INTO activations (activation_id, request_id, license_id, installation_id, hardware_fingerprint, status, created_at, updated_at) VALUES (:activation_id, :request_id, :license_id, :installation_id, :hardware_fingerprint, :status, :created_at, :updated_at)');
    $insert->execute([
        ':activation_id' => nitg_random_id('act_'),
        ':request_id' => $requestDbId,
        ':license_id' => $licenseDbId,
        ':installation_id' => (string)($request['installation_id'] ?? ''),
        ':hardware_fingerprint' => (string)($request['hardware_fingerprint'] ?? ''),
        ':status' => 'approved',
        ':created_at' => $stamp,
        ':updated_at' => $stamp,
    ]);
}

function nitg_get_license_modules_map(int $licenseDbId): array
{
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT module_code, is_enabled FROM license_modules WHERE license_id = :license_id');
    $stmt->execute([':license_id' => $licenseDbId]);
    $rows = $stmt->fetchAll();

    $map = [];
    foreach (nitg_module_codes() as $module) {
        $map[$module] = false;
    }

    foreach ($rows as $row) {
        $module = (string)($row['module_code'] ?? '');
        if ($module !== '' && array_key_exists($module, $map)) {
            $map[$module] = ((int)$row['is_enabled']) === 1;
        }
    }

    return $map;
}

function nitg_approve_activation_request(string $requestId, int $developerUserId, array $input): array
{
    $pdo = nitg_db();
    $request = nitg_get_request_by_request_id($requestId);
    if (!$request) {
        throw new RuntimeException('Activation request not found.');
    }

    $requestDbId = (int)($request['id'] ?? 0);
    if ($requestDbId <= 0) {
        throw new RuntimeException('Activation request database id is invalid.');
    }

    $existingLicense = nitg_find_license_for_request($request);
    if ($existingLicense) {
        $pdo->beginTransaction();
        try {
            $now = nitg_now_db();
            $licenseDbId = (int)($existingLicense['id'] ?? 0);
            if ($licenseDbId <= 0) {
                throw new RuntimeException('Existing license id is invalid.');
            }

            if (trim((string)($existingLicense['request_id'] ?? '')) === '') {
                $linkLicense = $pdo->prepare('UPDATE licenses SET request_id = :request_id, updated_at = :updated_at WHERE id = :id');
                $linkLicense->execute([
                    ':request_id' => (string)$request['request_id'],
                    ':updated_at' => $now,
                    ':id' => $licenseDbId,
                ]);
                $existingLicense['request_id'] = (string)$request['request_id'];
            }

            nitg_sync_request_approved_state($requestDbId, $licenseDbId, $developerUserId, $now);
            nitg_ensure_activation_record($request, $existingLicense, $now);

            nitg_record_event($licenseDbId, $requestDbId, 'activation_approved_sync', 'Activation request synchronized with existing license.', [
                'request_id' => (string)$request['request_id'],
                'license_id' => (string)($existingLicense['license_id'] ?? ''),
            ], 'developer', $developerUserId);

            $pdo->commit();

            $freshRequest = nitg_get_request_by_request_id($requestId) ?? $request;
            $freshLicense = nitg_get_license_by_db_id($licenseDbId) ?? $existingLicense;

            return [
                'request' => $freshRequest,
                'license' => $freshLicense,
                'license_bundle' => nitg_license_bundle_from_license_row($freshLicense),
                'reused_existing' => true,
            ];
        } catch (Throwable $e) {
            if ($pdo->inTransaction()) {
                $pdo->rollBack();
            }
            throw $e;
        }
    }

    $customerName = trim((string)($input['customer_name'] ?? ''));
    $schoolName = trim((string)($input['school_name'] ?? ''));
    $edition = trim((string)($input['edition'] ?? 'standard'));
    $validFrom = trim((string)($input['valid_from'] ?? ''));
    $expiresAt = trim((string)($input['expires_at'] ?? ''));
    $durationDays = (int)($input['license_duration'] ?? 0);
    $maxStudents = (int)($input['max_students'] ?? 0);
    $maxUsers = (int)($input['max_users'] ?? 0);
    $maxBranches = (int)($input['max_branches'] ?? 0);

    if ($customerName === '' || $schoolName === '' || $edition === '' || $validFrom === '' || $expiresAt === '') {
        throw new InvalidArgumentException('Missing required approval fields.');
    }

    $validFromTs = strtotime($validFrom . ' 00:00:00');
    $expiresAtTs = strtotime($expiresAt . ' 23:59:59');
    if ($validFromTs === false || $expiresAtTs === false || $expiresAtTs < $validFromTs) {
        throw new InvalidArgumentException('Invalid valid_from/expires_at range.');
    }

    if ($durationDays <= 0) {
        $durationDays = (int)max(1, floor(($expiresAtTs - $validFromTs) / 86400) + 1);
    }

    $modules = nitg_normalize_modules($input['modules'] ?? []);

    $licenseId = nitg_random_id('lic_');
    $issuedAt = nitg_now_iso8601();
    $payload = [
        'license_id' => $licenseId,
        'request_id' => (string)$request['request_id'],
        'installation_id' => (string)$request['installation_id'],
        'hardware_fingerprint' => (string)$request['hardware_fingerprint'],
        'fingerprint_version' => (string)$request['fingerprint_version'],
        'product_code' => (string)$request['product_code'],
        'customer_name' => $customerName,
        'school_name' => $schoolName,
        'edition' => $edition,
        'valid_from' => gmdate('Y-m-d\TH:i:s\Z', $validFromTs),
        'expires_at' => gmdate('Y-m-d\TH:i:s\Z', $expiresAtTs),
        'duration_days' => $durationDays,
        'limits' => [
            'max_students' => max(0, $maxStudents),
            'max_users' => max(0, $maxUsers),
            'max_branches' => max(0, $maxBranches),
        ],
        'modules' => $modules,
        'issued_at' => $issuedAt,
    ];

    $signed = nitg_sign_payload($payload);

    $pdo->beginTransaction();
    try {
        $now = nitg_now_db();

        $insertLicense = $pdo->prepare('INSERT INTO licenses (license_id, request_id, installation_id, hardware_fingerprint, fingerprint_version, customer_name, school_name, edition, valid_from, expires_at, duration_days, max_students, max_users, max_branches, payload_json, signature, key_id, signature_algorithm, status, created_at, updated_at, approved_by) VALUES (:license_id, :request_id, :installation_id, :hardware_fingerprint, :fingerprint_version, :customer_name, :school_name, :edition, :valid_from, :expires_at, :duration_days, :max_students, :max_users, :max_branches, :payload_json, :signature, :key_id, :signature_algorithm, :status, :created_at, :updated_at, :approved_by)');

        $insertLicense->execute([
            ':license_id' => $licenseId,
            ':request_id' => (string)$request['request_id'],
            ':installation_id' => (string)$request['installation_id'],
            ':hardware_fingerprint' => (string)$request['hardware_fingerprint'],
            ':fingerprint_version' => (string)$request['fingerprint_version'],
            ':customer_name' => $customerName,
            ':school_name' => $schoolName,
            ':edition' => $edition,
            ':valid_from' => gmdate('Y-m-d\TH:i:s\Z', $validFromTs),
            ':expires_at' => gmdate('Y-m-d\TH:i:s\Z', $expiresAtTs),
            ':duration_days' => $durationDays,
            ':max_students' => max(0, $maxStudents),
            ':max_users' => max(0, $maxUsers),
            ':max_branches' => max(0, $maxBranches),
            ':payload_json' => $signed['payload_json'],
            ':signature' => (string)$signed['signature'],
            ':key_id' => NITG_KEY_ID,
            ':signature_algorithm' => NITG_SIGNATURE_ALGORITHM,
            ':status' => 'active',
            ':created_at' => $now,
            ':updated_at' => $now,
            ':approved_by' => $developerUserId,
        ]);

        $licenseDbId = (int)$pdo->lastInsertId();

        $insertModule = $pdo->prepare('INSERT INTO license_modules (license_id, module_code, is_enabled, created_at) VALUES (:license_id, :module_code, :is_enabled, :created_at)');
        foreach ($modules as $code => $enabled) {
            $insertModule->execute([
                ':license_id' => $licenseDbId,
                ':module_code' => $code,
                ':is_enabled' => $enabled ? 1 : 0,
                ':created_at' => $now,
            ]);
        }

        nitg_sync_request_approved_state($requestDbId, $licenseDbId, $developerUserId, $now);

        $createdLicense = nitg_get_license_by_db_id($licenseDbId);
        if (!$createdLicense) {
            throw new RuntimeException('Failed to load created license.');
        }

        nitg_ensure_activation_record($request, $createdLicense, $now);

        nitg_record_event($licenseDbId, $requestDbId, 'activation_approved', 'Activation request approved.', [
            'request_id' => $requestId,
            'license_id' => $licenseId,
        ], 'developer', $developerUserId);

        $pdo->commit();

        return [
            'request' => nitg_get_request_by_request_id($requestId),
            'license' => $createdLicense,
            'license_bundle' => nitg_license_bundle_from_license_row($createdLicense),
            'reused_existing' => false,
        ];
    } catch (Throwable $e) {
        if ($pdo->inTransaction()) {
            $pdo->rollBack();
        }
        throw $e;
    }
}

function nitg_reject_activation_request(string $requestId, int $developerUserId, string $reason): array
{
    $request = nitg_get_request_by_request_id($requestId);
    if (!$request) {
        throw new RuntimeException('Activation request not found.');
    }
    if ((string)$request['status'] !== 'pending') {
        throw new RuntimeException('Only pending requests can be rejected.');
    }

    $reason = trim($reason);
    if ($reason === '') {
        $reason = 'Rejected by developer.';
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('UPDATE activation_requests SET status = :status, rejection_reason = :rejection_reason, rejected_at = :rejected_at, rejected_by = :rejected_by, updated_at = :updated_at WHERE id = :id');
    $now = nitg_now_db();
    $stmt->execute([
        ':status' => 'rejected',
        ':rejection_reason' => $reason,
        ':rejected_at' => $now,
        ':rejected_by' => $developerUserId,
        ':updated_at' => $now,
        ':id' => (int)$request['id'],
    ]);

    nitg_record_event(null, (int)$request['id'], 'activation_rejected', $reason, [
        'request_id' => $requestId,
        'reason' => $reason,
    ], 'developer', $developerUserId);

    return nitg_get_request_by_request_id($requestId) ?? $request;
}

function nitg_get_activation_status_payload(string $requestId): ?array
{
    $request = nitg_get_request_by_request_id($requestId);
    if (!$request) {
        return null;
    }

    $status = (string)($request['status'] ?? 'pending');
    $license = nitg_find_license_for_request($request);

    if ($status === 'rejected' && !$license) {
        return [
            'status' => 'rejected',
            'request_id' => $requestId,
            'reason' => (string)($request['rejection_reason'] ?? 'rejected'),
        ];
    }

    if ($status === 'approved' || $license) {
        if (!$license) {
            return [
                'status' => 'pending',
                'request_id' => $requestId,
            ];
        }

        return [
            'status' => 'approved',
            'request_id' => $requestId,
            'license_bundle' => nitg_license_bundle_from_license_row($license),
        ];
    }

    return [
        'status' => 'pending',
        'request_id' => $requestId,
    ];
}

function nitg_find_active_license_for_installation(string $installationId, string $hardwareFingerprint): ?array
{
    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM licenses WHERE installation_id = :installation_id AND hardware_fingerprint = :hardware_fingerprint AND status = :status ORDER BY id DESC LIMIT 1');
    $stmt->execute([
        ':installation_id' => $installationId,
        ':hardware_fingerprint' => $hardwareFingerprint,
        ':status' => 'active',
    ]);
    $row = $stmt->fetch();
    return $row ?: null;
}


function nitg_find_active_license_by_public_id(string $publicLicenseId): ?array
{
    $publicLicenseId = trim($publicLicenseId);
    if ($publicLicenseId === '') {
        return null;
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('SELECT * FROM licenses WHERE license_id = :license_id ORDER BY id DESC LIMIT 1');
    $stmt->execute([':license_id' => $publicLicenseId]);
    $row = $stmt->fetch();

    return $row ?: null;
}

function nitg_is_license_expired(array $license): bool
{
    $expiresAt = trim((string)($license['expires_at'] ?? ''));
    if ($expiresAt === '') {
        return true;
    }
    $ts = strtotime($expiresAt);
    if ($ts === false) {
        return true;
    }
    return time() > $ts;
}

function nitg_record_heartbeat(array $input): array
{
    $installationId = trim((string)($input['installation_id'] ?? ''));
    $hardwareFingerprint = trim((string)($input['hardware_fingerprint'] ?? ''));
    $publicLicenseId = trim((string)($input['license_id'] ?? ''));

    if ($installationId === '' || $hardwareFingerprint === '') {
        throw new InvalidArgumentException('installation_id and hardware_fingerprint are required.');
    }

    $license = null;
    if ($publicLicenseId !== '') {
        $license = nitg_find_active_license_by_public_id($publicLicenseId);
    }

    if (!$license) {
        $license = nitg_find_active_license_for_installation($installationId, $hardwareFingerprint);
    }

    $status = 'accepted';
    $licenseDbId = null;
    $licenseId = null;

    if (!$license) {
        $status = 'invalid_license';
    } else {
        $licenseDbId = (int)$license['id'];
        $licenseId = (string)$license['license_id'];

        if (nitg_is_license_expired($license)) {
            $status = 'expired';
            $pdo = nitg_db();
            $update = $pdo->prepare('UPDATE licenses SET status = :status, updated_at = :updated_at WHERE id = :id');
            $update->execute([
                ':status' => 'expired',
                ':updated_at' => nitg_now_db(),
                ':id' => $licenseDbId,
            ]);
        }
    }

    $pdo = nitg_db();
    $stmt = $pdo->prepare('INSERT INTO heartbeat_logs (license_id, installation_id, hardware_fingerprint, app_version, hostname, machine_type, status, request_payload_json, created_at, request_ip, user_agent, event_type) VALUES (:license_id, :installation_id, :hardware_fingerprint, :app_version, :hostname, :machine_type, :status, :request_payload_json, :created_at, :request_ip, :user_agent, :event_type)');
    $stmt->execute([
        ':license_id' => $licenseDbId,
        ':installation_id' => $installationId,
        ':hardware_fingerprint' => $hardwareFingerprint,
        ':app_version' => trim((string)($input['app_version'] ?? '')),
        ':hostname' => trim((string)($input['hostname'] ?? '')),
        ':machine_type' => trim((string)($input['machine_type'] ?? '')),
        ':status' => $status,
        ':request_payload_json' => json_encode($input, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES),
        ':created_at' => nitg_now_db(),
        ':request_ip' => trim((string)($_SERVER['REMOTE_ADDR'] ?? '')),
        ':user_agent' => trim((string)($_SERVER['HTTP_USER_AGENT'] ?? '')),
        ':event_type' => 'heartbeat',
    ]);

    $heartbeatLogId = (int)$pdo->lastInsertId();

    nitg_record_event($licenseDbId, null, 'heartbeat_received', 'Heartbeat received.', [
        'installation_id' => $installationId,
        'hardware_fingerprint' => $hardwareFingerprint,
        'status' => $status,
    ], 'appliance', null);

    return [
        'status' => $status,
        'license_id' => $licenseId,
        'expires_at' => $license['expires_at'] ?? null,
        'license_db_id' => $licenseDbId,
        'heartbeat_log_id' => $heartbeatLogId,
    ];
}
