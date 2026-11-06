<?php

declare(strict_types=1);

function nitg_v2_h(string $value): string
{
    return nitg_h($value);
}

function nitg_v2_base_url(string $path): string
{
    return $path;
}

function nitg_v2_lang_default(): string
{
    return 'en';
}

function nitg_v2_status_label_key(string $status): string
{
    return match (strtolower(trim($status))) {
        'pending' => 'pending',
        'approved' => 'approved',
        'rejected' => 'rejected',
        'active' => 'active',
        'expired' => 'expired',
        'revoked' => 'revoked',
        'suspended' => 'suspended',
        'clone_blocked' => 'clone_blocked',
        'online' => 'online',
        'recent' => 'recently_seen',
        'offline' => 'offline',
        default => 'status',
    };
}

function nitg_v2_status_badge_class(string $status): string
{
    return match (strtolower(trim($status))) {
        'approved', 'active', 'online', 'accepted' => 'badge badge-success',
        'pending', 'recent' => 'badge badge-warning',
        'rejected', 'revoked', 'offline', 'invalid_license', 'clone_blocked' => 'badge badge-danger',
        'suspended', 'expired' => 'badge badge-muted',
        default => 'badge badge-neutral',
    };
}

function nitg_v2_nav_items(): array
{
    return [
        '/dashboard' => 'dashboard',
        '/dashboard/live' => 'live_appliances',
        '/dashboard/pending' => 'pending_requests',
        '/dashboard/licenses' => 'licenses',
        '/dashboard/control' => 'license_control',
        '/dashboard/pages' => 'real_pages_catalog',
        '/dashboard/modules' => 'real_modules_catalog',
        '/dashboard/heartbeats' => 'heartbeats',
        '/dashboard/events' => 'events',
        '/dashboard/customers' => 'customers',
        '/dashboard/settings' => 'settings',
        '/dashboard/public-key' => 'public_key',
    ];
}

function nitg_v2_nav_icon(string $navPath): string
{
    return match ($navPath) {
        '/dashboard' => '▦',
        '/dashboard/live' => '◉',
        '/dashboard/pending' => '⧗',
        '/dashboard/licenses' => '⌁',
        '/dashboard/control' => '⚙',
        '/dashboard/pages' => '◫',
        '/dashboard/modules' => '◩',
        '/dashboard/heartbeats' => '∿',
        '/dashboard/events' => '☰',
        '/dashboard/customers' => '◍',
        '/dashboard/settings' => '⌘',
        '/dashboard/public-key' => '🗝',
        default => '•',
    };
}

function nitg_v2_is_active_nav(string $currentPath, string $navPath): bool
{
    if ($navPath === '/dashboard/control') {
        if ($currentPath === '/dashboard/control') {
            return true;
        }

        return (bool)preg_match('#^/dashboard/licenses/[^/]+/control$#', $currentPath);
    }

    if ($navPath === '/dashboard/licenses' && preg_match('#^/dashboard/licenses/[^/]+/control$#', $currentPath)) {
        return false;
    }

    if ($currentPath === $navPath) {
        return true;
    }

    return $navPath !== '/dashboard' && str_starts_with($currentPath, $navPath . '/');
}

function nitg_v2_approval_module_options(): array
{
    $options = [];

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

                $nameEn = trim((string)($row['name_en'] ?? ''));
                $nameAr = trim((string)($row['name_ar'] ?? ''));
                $label = $nameEn !== '' ? $nameEn : ($nameAr !== '' ? $nameAr : $moduleKey);
                $options[] = [
                    'module_key' => $moduleKey,
                    'label' => $label,
                ];
            }
        } catch (Throwable $e) {
            // fallback below
        }
    }

    if (!$options) {
        foreach (nitg_module_codes() as $moduleKey) {
            $moduleKey = trim((string)$moduleKey);
            if ($moduleKey === '') {
                continue;
            }
            $options[] = [
                'module_key' => $moduleKey,
                'label' => $moduleKey,
            ];
        }
    }

    return $options;
}

function nitg_v2_render_layout(string $titleKey, string $contentHtml, array $user, string $path, array $options = []): void
{
    $csrf = nitg_csrf_token();
    $flash = $options['flash'] ?? null;
    $lang = nitg_v2_lang_default();
    $autoRefresh = (int)($options['auto_refresh'] ?? 0);
    $pageClass = (string)($options['page_class'] ?? '');
    $title = (string)($options['title_text'] ?? 'Dashboard');

    $flashHtml = '';
    if (is_array($flash)) {
        $type = (string)($flash['type'] ?? 'info');
        $class = match ($type) {
            'success' => 'toast-success',
            'error' => 'toast-error',
            default => 'toast-info',
        };

        $flashHtml = '<div class="js-initial-toast" data-toast-type="' . nitg_v2_h($class) . '" data-toast-message="' . nitg_v2_h((string)($flash['message'] ?? '')) . '"></div>';
    }

    echo '<!doctype html>';
    echo '<html lang="en" dir="ltr">';
    echo '<head>';
    echo '<meta charset="utf-8">';
    echo '<meta name="viewport" content="width=device-width, initial-scale=1">';
    echo '<meta name="csrf-token" content="' . nitg_v2_h($csrf) . '">';
    echo '<title>' . nitg_v2_h($title) . '</title>';
    echo '<link rel="stylesheet" href="/assets/dashboard/dashboard.css?v=41">';
    echo '<link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/sweetalert2@11/dist/sweetalert2.min.css">';
    echo '<script src="https://cdn.jsdelivr.net/npm/sweetalert2@11" defer></script>';
    echo '<script src="/assets/dashboard/i18n.js?v=40" defer></script>';
    echo '<script src="/assets/dashboard/dashboard.js?v=41" defer></script>';
    echo '</head>';
    echo '<body class="dv2-body ' . nitg_v2_h($pageClass) . '" data-page="' . nitg_v2_h($path) . '" data-default-lang="' . nitg_v2_h($lang) . '" data-auto-refresh="' . $autoRefresh . '">';

    echo '<div class="dv2-shell">';
    echo '<aside class="dv2-sidebar">';
    echo '<div class="dv2-brand">';
    echo '<div class="dv2-brand-title">NITG License Server</div>';
    echo '<div class="dv2-brand-sub" data-i18n="developer_control_center">Developer Control Center</div>';
    echo '<div class="dv2-chip dv2-chip-online dv2-side-chip"><span class="dv2-dot"></span><span data-i18n="license_core_secure_online">License Core / Secure / Online</span></div>';
    echo '</div>';

    echo '<nav class="dv2-nav">';
    foreach (nitg_v2_nav_items() as $itemPath => $labelKey) {
        $activeClass = nitg_v2_is_active_nav($path, $itemPath) ? ' active' : '';
        echo '<a class="dv2-nav-link' . $activeClass . '" href="' . nitg_v2_h($itemPath) . '" data-i18n="' . nitg_v2_h($labelKey) . '"><span class="dv2-nav-ico">' . nitg_v2_h(nitg_v2_nav_icon($itemPath)) . '</span><span class="dv2-nav-label">' . nitg_v2_h(ucwords(str_replace('_', ' ', $labelKey))) . '</span></a>';
    }
    echo '</nav>';

    echo '<div class="dv2-side-footer">';
    echo '<div class="dv2-user"><span data-i18n="logged_in_as">Logged in as</span>: <strong>' . nitg_v2_h((string)$user['username']) . '</strong></div>';
    echo '<a class="dv2-btn dv2-btn-ghost" href="/logout" data-i18n="logout">Logout</a>';
    echo '</div>';

    echo '</aside>';

    echo '<main class="dv2-main">';
    echo '<header class="dv2-topbar">';
    echo '<div>';
    echo '<h1 class="dv2-title" data-i18n="' . nitg_v2_h($titleKey) . '">' . nitg_v2_h($title) . '</h1>';
    echo '<div class="dv2-top-meta"><span data-i18n="server_time">Server Time</span>: <code>' . nitg_v2_h(nitg_now_iso8601()) . '</code></div>';
    if ($autoRefresh > 0) {
        echo '<div class="dv2-top-meta"><span data-i18n="auto_refresh">Auto refresh</span>: <strong>' . (int)$autoRefresh . 's</strong></div>';
    }
    echo '</div>';

    echo '<div class="dv2-top-actions">';
    echo '<button class="dv2-btn dv2-btn-ghost js-refresh-page" type="button" data-i18n="refresh">Refresh</button>';
    echo '<span class="dv2-chip dv2-chip-online"><span class="dv2-dot"></span><span data-i18n="server_status_online">Server Status: Online</span></span>';
    echo '<span class="dv2-chip dv2-chip-user"><span data-i18n="logged_in_as">Logged in as</span>: <strong>' . nitg_v2_h((string)$user['username']) . '</strong></span>';
    echo '<div class="dv2-lang-switch">';
    echo '<button class="dv2-btn dv2-btn-ghost js-set-lang" data-lang="en" type="button">EN</button>';
    echo '<button class="dv2-btn dv2-btn-ghost js-set-lang" data-lang="ar" type="button">AR</button>';
    echo '</div>';
    echo '</div>';

    echo '</header>';
    echo '<section class="dv2-content">';
    echo $flashHtml;
    echo $contentHtml;
    echo '<footer class="dv2-footer"><span data-i18n="developed_by">Developed by Abdul-Rahman Tolba Mohamed</span></footer>';
    echo '</section>';
    echo '</main>';
    echo '</div>';

    echo '<div id="dv2-toast-container" class="dv2-toast-container" aria-live="polite"></div>';

    echo '</body></html>';
}

function nitg_v2_card(string $labelKey, string $value, string $icon = ''): string
{
    $iconHtml = $icon !== '' ? '<span class="dv2-kpi-icon">' . nitg_v2_h($icon) . '</span>' : '';
    return '<article class="dv2-kpi-card">' . $iconHtml . '<div class="dv2-kpi-value">' . nitg_v2_h($value) . '</div><div class="dv2-kpi-label" data-i18n="' . nitg_v2_h($labelKey) . '">' . nitg_v2_h(ucwords(str_replace('_', ' ', $labelKey))) . '</div></article>';
}

function nitg_v2_render_home(array $data): string
{
    $kpis = $data['kpis'];
    $online = $data['online'];
    $latestRequests = $data['latest_requests'];
    $latestHeartbeats = $data['latest_heartbeats'];
    $latestEvents = $data['latest_events'];

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head">
            <h2 data-i18n="developer_dashboard_title">Developer Dashboard</h2>
            <p class="dv2-muted" data-i18n="developer_dashboard_subtitle">Monitor activations, licenses, connected appliances, and remote control policies.</p>
            <div class="dv2-inline-actions">
                <span class="dv2-chip dv2-chip-online"><span class="dv2-dot"></span><span data-i18n="server_status_online">Server Status: Online</span></span>
                <span class="dv2-chip"><span data-i18n="heartbeats_today">Heartbeats Today</span>: <strong><?= (int)($kpis['heartbeats_today'] ?? 0) ?></strong></span>
                <span class="dv2-chip"><span data-i18n="latest_activation_requests">Latest Activation Requests</span>: <strong><?= count($latestRequests) ?></strong></span>
                <span class="dv2-chip"><span data-i18n="server_time">Server Time</span>: <code><?= nitg_v2_h((string)($kpis['server_time'] ?? nitg_now_iso8601())) ?></code></span>
            </div>
        </header>
    </section>

    <section class="dv2-kpi-grid">
        <?= nitg_v2_card('pending_requests', (string)($kpis['pending'] ?? 0), '⏳') ?>
        <?= nitg_v2_card('active_licenses', (string)($kpis['active'] ?? 0), '✅') ?>
        <?= nitg_v2_card('expired_licenses', (string)($kpis['expired'] ?? 0), '⌛') ?>
        <?= nitg_v2_card('suspended_licenses', (string)($kpis['suspended'] ?? 0), '⛔') ?>
        <?= nitg_v2_card('revoked_licenses', (string)($kpis['revoked'] ?? 0), '🛑') ?>
        <?= nitg_v2_card('online_appliances_now', (string)($online['online'] ?? 0), '🟢') ?>
        <?= nitg_v2_card('offline_appliances', (string)($online['offline'] ?? 0), '🔴') ?>
        <?= nitg_v2_card('heartbeats_today', (string)($kpis['heartbeats_today'] ?? 0), '📡') ?>
        <?= nitg_v2_card('possible_clone_alerts', (string)($kpis['clone_alerts'] ?? 0), '⚠️') ?>
    </section>

    <section class="dv2-grid-3">
        <article class="dv2-panel">
            <header class="dv2-panel-head">
                <h2 data-i18n="latest_activation_requests">Latest Activation Requests</h2>
            </header>
            <div class="dv2-table-wrap">
                <table class="dv2-table">
                    <thead>
                    <tr>
                        <th data-i18n="request_id">Request ID</th>
                        <th data-i18n="product">Product</th>
                        <th data-i18n="hostname">Hostname</th>
                        <th data-i18n="status">Status</th>
                        <th data-i18n="created_at">Created At</th>
                    </tr>
                    </thead>
                    <tbody>
                    <?php foreach ($latestRequests as $row): ?>
                        <tr>
                            <td><code><?= nitg_v2_h((string)$row['request_id']) ?></code></td>
                            <td><?= nitg_v2_h((string)$row['product_code']) ?></td>
                            <td><?= nitg_v2_h((string)$row['hostname']) ?></td>
                            <td><span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)$row['status'])) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)$row['status'])) ?>"><?= nitg_v2_h((string)$row['status']) ?></span></td>
                            <td><?= nitg_v2_h((string)$row['created_at']) ?></td>
                        </tr>
                    <?php endforeach; ?>
                    </tbody>
                </table>
            </div>
        </article>

        <article class="dv2-panel">
            <header class="dv2-panel-head">
                <h2 data-i18n="latest_heartbeats">Latest Heartbeats</h2>
            </header>
            <div class="dv2-table-wrap">
                <table class="dv2-table">
                    <thead>
                    <tr>
                        <th data-i18n="time">Time</th>
                        <th data-i18n="license_id">License</th>
                        <th data-i18n="ip_address">IP</th>
                        <th data-i18n="status">Status</th>
                    </tr>
                    </thead>
                    <tbody>
                    <?php foreach ($latestHeartbeats as $row): ?>
                        <tr>
                            <td><?= nitg_v2_h((string)$row['created_at']) ?></td>
                            <td><code><?= nitg_v2_h((string)($row['public_license_id'] ?? '-')) ?></code></td>
                            <td><?= nitg_v2_h((string)$row['request_ip']) ?></td>
                            <td><span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)$row['status'])) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)$row['status'])) ?>"><?= nitg_v2_h((string)$row['status']) ?></span></td>
                        </tr>
                    <?php endforeach; ?>
                    </tbody>
                </table>
            </div>
        </article>

        <article class="dv2-panel">
            <header class="dv2-panel-head">
                <h2 data-i18n="latest_audit_events">Latest Audit Events</h2>
            </header>
            <div class="dv2-table-wrap">
                <table class="dv2-table">
                    <thead>
                    <tr>
                        <th data-i18n="time">Time</th>
                        <th data-i18n="event_type">Event</th>
                        <th data-i18n="license_id">License</th>
                    </tr>
                    </thead>
                    <tbody>
                    <?php foreach ($latestEvents as $row): ?>
                        <tr>
                            <td><?= nitg_v2_h((string)$row['created_at']) ?></td>
                            <td><?= nitg_v2_h((string)$row['event_type']) ?></td>
                            <td><code><?= nitg_v2_h((string)($row['public_license_id'] ?? '-')) ?></code></td>
                        </tr>
                    <?php endforeach; ?>
                    </tbody>
                </table>
            </div>
        </article>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_live(array $rows, array $filters, array $cloneAlerts = []): string
{
    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head dv2-head-wrap">
            <div>
                <h2 data-i18n="live_appliances">Live Appliances</h2>
                <p class="dv2-muted" data-i18n="live_status_legend">Green: Online (<=5m), Amber: Recently Seen (5-30m), Red: Offline (>30m)</p>
                <p class="dv2-muted" data-i18n="auto_refresh_every_10s">Auto refresh every 10s</p>
            </div>
            <div class="dv2-inline-actions">
                <button class="dv2-btn dv2-btn-ghost js-refresh-page" type="button" data-i18n="refresh_now">Refresh now</button>
            </div>
        </header>

        <form class="dv2-filter-grid" method="get">
            <input type="hidden" name="refresh" value="10">
            <div>
                <label data-i18n="search">Search</label>
                <input name="search" value="<?= nitg_v2_h((string)($filters['search'] ?? '')) ?>" placeholder="customer/license/ip/hostname" data-i18n-placeholder="live_search_placeholder">
            </div>
            <div>
                <label data-i18n="online_status">Online Status</label>
                <select name="online_filter">
                    <option value="all" <?= (($filters['online_filter'] ?? 'all') === 'all') ? 'selected' : '' ?> data-i18n="all">All</option>
                    <option value="online" <?= (($filters['online_filter'] ?? '') === 'online') ? 'selected' : '' ?> data-i18n="online">Online</option>
                    <option value="recent" <?= (($filters['online_filter'] ?? '') === 'recent') ? 'selected' : '' ?> data-i18n="recently_seen">Recently Seen</option>
                    <option value="offline" <?= (($filters['online_filter'] ?? '') === 'offline') ? 'selected' : '' ?> data-i18n="offline">Offline</option>
                </select>
            </div>
            <div class="dv2-filter-actions">
                <button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button>
            </div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead>
                <tr>
                    <th data-i18n="license_id">License</th>
                    <th data-i18n="activation_id">Activation</th>
                    <th data-i18n="institution_status">Institution / Status</th>
                    <th data-i18n="hostname">Hostname</th>
                    <th data-i18n="machine_type">Machine Type</th>
                    <th data-i18n="ip_address">IP</th>
                    <th data-i18n="last_seen_at">Last Seen</th>
                    <th data-i18n="connection_lamp">Connection Lamp</th>
                    <th data-i18n="app_version">App Version</th>
                    <th data-i18n="hardware_fingerprint">Hardware</th>
                    <th data-i18n="clone_warning">Clone</th>
                    <th data-i18n="actions">Actions</th>
                </tr>
                </thead>
                <tbody id="liveTableBody">
                <?php if ($rows === []): ?>
                    <tr>
                        <td colspan="12">
                            <div class="empty-state">
                                <div class="icon">📭</div>
                                <p data-i18n="no_live_appliances">No live appliances found.</p>
                            </div>
                        </td>
                    </tr>
                <?php endif; ?>
                <?php foreach ($rows as $row): ?>
                    <?php
                    $licensePublic = (string)($row['public_license_id'] ?? '');
                    $onlineStatus = (string)($row['online_status'] ?? 'offline');
                    $effectiveLicenseStatus = strtolower(trim((string)($row['effective_license_status'] ?? 'active')));
                    $cloneBlocked = !empty($row['clone_blocked']);
                    $lampClass = 'status-dot offline';
                    if ($cloneBlocked || in_array($effectiveLicenseStatus, ['revoked', 'suspended'], true)) {
                        $lampClass = 'status-dot danger';
                    } elseif ($onlineStatus === 'online') {
                        $lampClass = 'status-dot online';
                    } elseif ($onlineStatus === 'recent') {
                        $lampClass = 'status-dot recent';
                    }
                    ?>
                    <tr>
                        <td><code><?= nitg_v2_h($licensePublic !== '' ? $licensePublic : '-') ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['activation_public_id'] ?? $row['activation_id'] ?? '-')) ?></code></td>
                        <td>
                            <div class="dv2-live-school"><span class="<?= nitg_v2_h($lampClass) ?>" aria-hidden="true"></span> <strong><?= nitg_v2_h((string)($row['school_name'] ?? '-')) ?></strong> — <span data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key($onlineStatus)) ?>"><?= nitg_v2_h($onlineStatus) ?></span></div>
                            <small><?= nitg_v2_h((string)($row['customer_name'] ?? '-')) ?></small>
                            <br><span class="<?= nitg_v2_h(nitg_v2_status_badge_class($onlineStatus)) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key($onlineStatus)) ?>"><?= nitg_v2_h($onlineStatus) ?></span>
                            <?php if ($cloneBlocked): ?>
                                <span class="badge badge-danger" data-i18n="clone_blocked">Clone Blocked</span>
                            <?php endif; ?>
                        </td>
                        <td><?= nitg_v2_h((string)($row['hostname'] ?? '-')) ?></td>
                        <td><?= nitg_v2_h((string)($row['machine_type'] ?? '-')) ?></td>
                        <td><?= nitg_v2_h((string)($row['request_ip'] ?? '-')) ?></td>
                        <td><?= nitg_v2_h((string)($row['last_seen_at'] ?? '-')) ?></td>
                        <td><span class="<?= nitg_v2_h($lampClass) ?>" aria-hidden="true"></span></td>
                        <td><?= nitg_v2_h((string)($row['app_version'] ?? '-')) ?></td>
                        <td><code><?= nitg_v2_h((string)($row['hardware_fingerprint_short'] ?? '-')) ?></code></td>
                        <td>
                            <?php if ($cloneBlocked): ?>
                                <span class="badge badge-danger" data-i18n="clone_blocked">Clone Blocked</span>
                            <?php elseif (!empty($row['clone_warning'])): ?>
                                <span class="badge badge-warning" data-i18n="possible_clone_detected">Clone</span>
                            <?php else: ?>
                                -
                            <?php endif; ?>
                        </td>
                        <td>
                            <?php if ($licensePublic !== ''): ?>
                                <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/licenses/<?= rawurlencode($licensePublic) ?>" data-i18n="view_license">View License</a>
                                <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/heartbeats?license_id=<?= rawurlencode($licensePublic) ?>" data-i18n="view_heartbeats">View Heartbeats</a>
                            <?php else: ?>
                                -
                            <?php endif; ?>
                        </td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>

    <section class="dv2-panel">
        <header class="dv2-panel-head">
            <h2 data-i18n="clone_alerts">Clone Alerts</h2>
        </header>
        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead>
                <tr>
                    <th data-i18n="license_id">License</th>
                    <th data-i18n="activation_id">Activation</th>
                    <th data-i18n="customer">Customer</th>
                    <th data-i18n="reason">Reason</th>
                    <th data-i18n="severity">Severity</th>
                    <th data-i18n="action_taken">Action</th>
                    <th data-i18n="hardware_fingerprint">Observed / Trusted FP</th>
                    <th data-i18n="ip_address">Observed / Trusted IP</th>
                    <th data-i18n="created_at">Created</th>
                </tr>
                </thead>
                <tbody>
                <?php if ($cloneAlerts === []): ?>
                    <tr>
                        <td colspan="9">
                            <div class="empty-state">
                                <div class="icon">🛡️</div>
                                <p data-i18n="no_clone_alerts">No clone alerts recorded.</p>
                            </div>
                        </td>
                    </tr>
                <?php endif; ?>
                <?php foreach ($cloneAlerts as $alert): ?>
                    <tr>
                        <td><code><?= nitg_v2_h((string)($alert['license_id'] ?? '-')) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($alert['activation_id'] ?? '-')) ?></code></td>
                        <td><?= nitg_v2_h((string)($alert['customer_name'] ?? '-')) ?><br><small><?= nitg_v2_h((string)($alert['school_name'] ?? '')) ?></small></td>
                        <td><?= nitg_v2_h((string)($alert['reason'] ?? '-')) ?></td>
                        <td><span class="<?= nitg_v2_h(strtolower((string)($alert['severity'] ?? '')) === 'critical' ? 'badge badge-danger' : 'badge badge-warning') ?>"><?= nitg_v2_h((string)($alert['severity'] ?? '-')) ?></span></td>
                        <td><?= nitg_v2_h((string)($alert['action_taken'] ?? '-')) ?></td>
                        <td><code><?= nitg_v2_h(nitg_shorten((string)($alert['observed_hardware_fingerprint'] ?? '-'), 20)) ?></code><br><small><?= nitg_v2_h(nitg_shorten((string)($alert['trusted_hardware_fingerprint'] ?? '-'), 20)) ?></small></td>
                        <td><?= nitg_v2_h((string)($alert['observed_ip'] ?? '-')) ?><br><small><?= nitg_v2_h((string)($alert['trusted_ip'] ?? '-')) ?></small></td>
                        <td><?= nitg_v2_h((string)($alert['created_at'] ?? '-')) ?></td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_pending(array $data, array $filters, string $csrfToken): string
{
    $rows = $data['rows'];
    $customers = $data['customers'];

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head">
            <h2 data-i18n="pending_requests">Pending Requests</h2>
        </header>

        <form class="dv2-filter-grid" method="get">
            <div>
                <label data-i18n="search">Search</label>
                <input name="search" value="<?= nitg_v2_h((string)($filters['search'] ?? '')) ?>">
            </div>
            <div>
                <label data-i18n="machine_type">Machine Type</label>
                <input name="machine_type" value="<?= nitg_v2_h((string)($filters['machine_type'] ?? '')) ?>">
            </div>
            <div>
                <label data-i18n="date_from">Date From</label>
                <input type="date" name="date_from" value="<?= nitg_v2_h((string)($filters['date_from'] ?? '')) ?>">
            </div>
            <div>
                <label data-i18n="date_to">Date To</label>
                <input type="date" name="date_to" value="<?= nitg_v2_h((string)($filters['date_to'] ?? '')) ?>">
            </div>
            <div class="dv2-filter-actions">
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="apply_filters">Apply Filters</button>
            </div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table" id="pendingTable">
                <thead>
                <tr>
                    <th data-i18n="request_id">Request</th>
                    <th data-i18n="product">Product</th>
                    <th data-i18n="app_version">App Version</th>
                    <th data-i18n="hostname">Hostname</th>
                    <th data-i18n="machine_type">Machine</th>
                    <th data-i18n="ip_address">IP</th>
                    <th data-i18n="hardware_fingerprint">Fingerprint</th>
                    <th data-i18n="created_at">Created</th>
                    <th data-i18n="status">Status</th>
                    <th data-i18n="actions">Actions</th>
                </tr>
                </thead>
                <tbody>
                <?php if ($rows === []): ?>
                    <tr>
                        <td colspan="10">
                            <div class="empty-state">
                                <div class="icon">📄</div>
                                <p data-i18n="empty_placeholder">No records yet</p>
                            </div>
                        </td>
                    </tr>
                <?php endif; ?>
                <?php foreach ($rows as $row): ?>
                    <?php $metadataJson = json_encode((array)($row['metadata'] ?? []), JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRETTY_PRINT); ?>
                    <tr data-pending-row="<?= nitg_v2_h((string)$row['request_id']) ?>">
                        <td><code><?= nitg_v2_h((string)$row['request_id']) ?></code></td>
                        <td><?= nitg_v2_h((string)$row['product_code']) ?></td>
                        <td><?= nitg_v2_h((string)$row['app_version']) ?></td>
                        <td><?= nitg_v2_h((string)$row['hostname']) ?></td>
                        <td><?= nitg_v2_h((string)$row['machine_type']) ?></td>
                        <td><?= nitg_v2_h((string)$row['request_ip']) ?></td>
                        <td>
                            <code><?= nitg_v2_h((string)$row['hardware_fingerprint_short']) ?></code>
                            <button type="button" class="dv2-btn dv2-btn-ghost dv2-btn-xs js-copy" data-copy="<?= nitg_v2_h((string)$row['hardware_fingerprint']) ?>" data-i18n="copy">Copy</button>
                        </td>
                        <td><?= nitg_v2_h((string)$row['created_at']) ?></td>
                        <td><span class="badge badge-warning" data-i18n="pending">Pending</span></td>
                        <td>
                            <button type="button" class="dv2-btn dv2-btn-ghost dv2-btn-xs js-open-modal" data-target="pendingDetailsModal" data-details="<?= nitg_v2_h((string)$metadataJson) ?>" data-i18n="view_details">View Details</button>
                            <button type="button" class="dv2-btn dv2-btn-primary dv2-btn-xs js-open-approve" data-request-id="<?= nitg_v2_h((string)$row['request_id']) ?>" data-i18n="approve">Approve</button>
                            <button type="button" class="dv2-btn dv2-btn-danger dv2-btn-xs js-open-reject" data-request-id="<?= nitg_v2_h((string)$row['request_id']) ?>" data-i18n="reject">Reject</button>
                        </td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>

    <dialog id="pendingDetailsModal" class="dv2-modal">
        <form method="dialog" class="dv2-modal-card">
            <header><h3 data-i18n="request_details">Request Details</h3></header>
            <textarea id="pendingDetailsContent" readonly></textarea>
            <footer><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="close">Close</button></footer>
        </form>
    </dialog>

    <dialog id="approveModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-success-mode="remove-pending-row">
            <header><h3 data-i18n="approve_request">Approve Request</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="approve_request">
            <input type="hidden" name="request_id" id="approve_request_id" value="">

            <div class="dv2-form-grid">
                <div>
                    <label data-i18n="customer_select">Customer Select</label>
                    <input list="v2CustomersList" id="approve_customer_pick" placeholder="Existing customer">
                    <datalist id="v2CustomersList">
                        <?php foreach ($customers as $customer): ?>
                            <option value="<?= nitg_v2_h((string)$customer['customer_name']) ?>|<?= nitg_v2_h((string)$customer['school_name']) ?>"></option>
                        <?php endforeach; ?>
                    </datalist>
                </div>
                <div><label data-i18n="customer_name">Customer Name</label><input name="customer_name" id="approve_customer_name" required></div>
                <div><label data-i18n="school_name">School Name</label><input name="school_name" id="approve_school_name" required></div>
                <div><label data-i18n="edition">Edition</label><input name="edition" value="enterprise" required></div>
                <div><label data-i18n="valid_from">Valid From</label><input type="date" name="valid_from" value="<?= nitg_v2_h(gmdate('Y-m-d')) ?>" required></div>
                <div><label data-i18n="duration">Duration</label><select name="duration_shortcut"><option value="custom" data-i18n="custom">Custom</option><option value="trial_7">Trial 7 days</option><option value="month_1">1 Month</option><option value="month_3">3 Months</option><option value="month_6">6 Months</option><option value="year_1">1 Year</option></select></div>
                <div><label data-i18n="expires_at">Expires At</label><input type="date" name="expires_at" value="<?= nitg_v2_h(gmdate('Y-m-d', strtotime('+365 days'))) ?>" required></div>
                <div><label data-i18n="max_students">Max Students</label><input type="number" name="max_students" value="2000" min="0" required></div>
                <div><label data-i18n="max_users">Max Users</label><input type="number" name="max_users" value="100" min="0" required></div>
                <div><label data-i18n="max_branches">Max Branches</label><input type="number" name="max_branches" value="5" min="0" required></div>
                <div><label data-i18n="phone">Phone</label><input name="customer_phone"></div>
                <div><label data-i18n="email">Email</label><input name="customer_email"></div>
                <div><label data-i18n="notes">Notes</label><input name="notes"></div>
            </div>

            <fieldset class="dv2-fieldset">
                <legend data-i18n="real_modules">Real System Modules</legend>
                <p class="dv2-inline-note" data-i18n="modules_inventory_note">Modules below are loaded from real inventory imported from VM1.</p>
                <?php foreach (nitg_v2_approval_module_options() as $moduleRow): ?>
                    <label class="dv2-inline-check">
                        <input type="checkbox" name="modules[<?= nitg_v2_h((string)$moduleRow['module_key']) ?>]" value="1" checked>
                        <span><?= nitg_v2_h((string)$moduleRow['label']) ?></span>
                        <small><code><?= nitg_v2_h((string)$moduleRow['module_key']) ?></code></small>
                    </label>
                <?php endforeach; ?>
            </fieldset>

            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="approveModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="approve">Approve</button>
            </footer>
        </form>
    </dialog>

    <dialog id="rejectModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-success-mode="remove-pending-row" data-confirm-key="confirm_reject">
            <header><h3 data-i18n="reject_request">Reject Request</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="reject_request">
            <input type="hidden" name="request_id" id="reject_request_id" value="">
            <label data-i18n="rejection_reason">Rejection Reason</label>
            <textarea name="rejection_reason" required></textarea>
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="rejectModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-danger" data-i18n="reject">Reject</button>
            </footer>
        </form>
    </dialog>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_license_action_modals(array $pendingRequests, string $csrfToken): string
{
    ob_start();
    ?>
    <dialog id="renewModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action">
            <header><h3 data-i18n="renew_license">Renew License</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="renew_license">
            <input type="hidden" name="license_id" id="renew_license_id" value="">
            <label data-i18n="new_expires_at">New Expires At</label>
            <input type="date" name="new_expires_at" required>
            <label data-i18n="notes">Notes</label>
            <input name="notes">
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="renewModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="renew">Renew</button>
            </footer>
        </form>
    </dialog>

    <dialog id="modulesModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action">
            <header><h3 data-i18n="edit_modules">Edit Modules</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="edit_modules">
            <input type="hidden" name="license_id" id="modules_license_id" value="">
            <input type="hidden" id="modules_source_json" value="">
            <fieldset class="dv2-fieldset">
                <legend data-i18n="modules">Modules</legend>
                <?php foreach (nitg_module_codes() as $moduleCode): ?>
                    <label class="dv2-inline-check"><input class="js-module-checkbox" type="checkbox" name="modules[<?= nitg_v2_h($moduleCode) ?>]" value="1" data-module="<?= nitg_v2_h($moduleCode) ?>"> <?= nitg_v2_h($moduleCode) ?></label>
                <?php endforeach; ?>
            </fieldset>
            <label data-i18n="notes">Notes</label>
            <input name="notes">
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="modulesModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="save">Save</button>
            </footer>
        </form>
    </dialog>

    <dialog id="limitsModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action">
            <header><h3 data-i18n="edit_limits">Edit Limits</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="edit_limits">
            <input type="hidden" name="license_id" id="limits_license_id" value="">
            <div class="dv2-form-grid">
                <div><label data-i18n="max_students">Max Students</label><input type="number" id="limits_max_students" name="max_students" min="0" required></div>
                <div><label data-i18n="max_users">Max Users</label><input type="number" id="limits_max_users" name="max_users" min="0" required></div>
                <div><label data-i18n="max_branches">Max Branches</label><input type="number" id="limits_max_branches" name="max_branches" min="0" required></div>
            </div>
            <label data-i18n="notes">Notes</label>
            <input name="notes">
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="limitsModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="save">Save</button>
            </footer>
        </form>
    </dialog>

    <dialog id="policyModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-confirm-key="confirm_policy_update">
            <header><h3 data-i18n="license_policy_control">License Policy Control</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="update_license_policy">
            <input type="hidden" name="license_id" id="policy_license_id" value="">

            <label class="dv2-inline-check"><input type="checkbox" id="policy_system_disabled" name="system_disabled" value="1"> <span data-i18n="disable_system_completely">Disable whole system for this institution</span></label>
            <label data-i18n="disable_reason">Disable Reason</label>
            <textarea name="system_disabled_reason" id="policy_system_disabled_reason" placeholder="Fraud/clone/suspicious behavior"></textarea>

            <fieldset class="dv2-fieldset">
                <legend data-i18n="disabled_pages">Disabled Pages</legend>
                <?php foreach (nitg_policy_page_codes() as $pageCode): ?>
                    <label class="dv2-inline-check"><input class="js-policy-page" type="checkbox" name="disabled_pages[]" value="<?= nitg_v2_h($pageCode) ?>"> <?= nitg_v2_h($pageCode) ?></label>
                <?php endforeach; ?>
            </fieldset>

            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="policyModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="apply_policy">Apply Policy</button>
            </footer>
        </form>
    </dialog>

    <dialog id="suspendModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-confirm-key="confirm_suspend">
            <header><h3 data-i18n="suspend_license">Suspend License</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="suspend_license">
            <input type="hidden" name="license_id" id="suspend_license_id" value="">
            <label data-i18n="reason">Reason</label>
            <textarea name="reason" required></textarea>
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="suspendModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-warning" data-i18n="suspend">Suspend</button>
            </footer>
        </form>
    </dialog>

    <dialog id="revokeModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-confirm-key="confirm_revoke">
            <header><h3 data-i18n="revoke_license">Revoke License</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="revoke_license">
            <input type="hidden" name="license_id" id="revoke_license_id" value="">
            <label data-i18n="reason">Reason</label>
            <textarea name="reason" required></textarea>
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="revokeModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-danger" data-i18n="revoke">Revoke</button>
            </footer>
        </form>
    </dialog>

    <dialog id="reissueModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-confirm-key="confirm_reissue">
            <header><h3 data-i18n="reissue_license">Reissue License</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="reissue_license">
            <input type="hidden" name="license_id" id="reissue_license_id" value="">
            <label data-i18n="pending_request">Pending Request</label>
            <select name="pending_request_id" required>
                <option value="" data-i18n="select">Select</option>
                <?php foreach ($pendingRequests as $pending): ?>
                    <option value="<?= nitg_v2_h((string)$pending['request_id']) ?>"><?= nitg_v2_h((string)$pending['request_id']) ?> | <?= nitg_v2_h((string)$pending['hostname']) ?></option>
                <?php endforeach; ?>
            </select>
            <label data-i18n="reason">Reason</label>
            <textarea name="reason" required></textarea>
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="reissueModal" data-i18n="cancel">Cancel</button>
                <button type="submit" class="dv2-btn dv2-btn-primary" data-i18n="reissue">Reissue</button>
            </footer>
        </form>
    </dialog>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_licenses(array $data, array $filters, string $csrfToken): string
{
    $rows = $data['rows'];
    $pendingRequests = $data['pending_requests'];

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head">
            <h2 data-i18n="licenses">Licenses</h2>
        </header>

        <form class="dv2-filter-grid" method="get">
            <div><label data-i18n="search">Search</label><input name="search" value="<?= nitg_v2_h((string)($filters['search'] ?? '')) ?>"></div>
            <div><label data-i18n="status">Status</label><select name="status"><option value="" data-i18n="all">All</option><option value="active" <?= (($filters['status'] ?? '') === 'active') ? 'selected' : '' ?> data-i18n="active">Active</option><option value="expired" <?= (($filters['status'] ?? '') === 'expired') ? 'selected' : '' ?> data-i18n="expired">Expired</option><option value="suspended" <?= (($filters['status'] ?? '') === 'suspended') ? 'selected' : '' ?> data-i18n="suspended">Suspended</option><option value="revoked" <?= (($filters['status'] ?? '') === 'revoked') ? 'selected' : '' ?> data-i18n="revoked">Revoked</option></select></div>
            <div><label data-i18n="customer">Customer</label><input name="customer" value="<?= nitg_v2_h((string)($filters['customer'] ?? '')) ?>"></div>
            <div><label data-i18n="module">Module</label><select name="module"><option value="" data-i18n="all">All</option><?php foreach (nitg_module_codes() as $moduleCode): ?><option value="<?= nitg_v2_h($moduleCode) ?>" <?= (($filters['module'] ?? '') === $moduleCode) ? 'selected' : '' ?>><?= nitg_v2_h($moduleCode) ?></option><?php endforeach; ?></select></div>
            <div><label data-i18n="expiry_from">Expiry From</label><input type="date" name="expiry_from" value="<?= nitg_v2_h((string)($filters['expiry_from'] ?? '')) ?>"></div>
            <div><label data-i18n="expiry_to">Expiry To</label><input type="date" name="expiry_to" value="<?= nitg_v2_h((string)($filters['expiry_to'] ?? '')) ?>"></div>
            <div><label data-i18n="online_status">Online</label><select name="online_status"><option value="all" <?= (($filters['online_status'] ?? 'all') === 'all') ? 'selected' : '' ?> data-i18n="all">All</option><option value="online" <?= (($filters['online_status'] ?? '') === 'online') ? 'selected' : '' ?> data-i18n="online">Online</option><option value="recent" <?= (($filters['online_status'] ?? '') === 'recent') ? 'selected' : '' ?> data-i18n="recently_seen">Recently Seen</option><option value="offline" <?= (($filters['online_status'] ?? '') === 'offline') ? 'selected' : '' ?> data-i18n="offline">Offline</option></select></div>
            <div class="dv2-filter-actions"><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button></div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead>
                <tr>
                    <th data-i18n="license_id">License ID</th>
                    <th data-i18n="request_id">Request</th>
                    <th data-i18n="activation_id">Activation</th>
                    <th data-i18n="customer">Customer</th>
                    <th data-i18n="edition">Edition</th>
                    <th data-i18n="status">Status</th>
                    <th data-i18n="validity">Validity</th>
                    <th data-i18n="remaining_days">Remaining</th>
                    <th data-i18n="modules">Modules</th>
                    <th data-i18n="limits">Limits</th>
                    <th data-i18n="last_seen_at">Last Seen</th>
                    <th data-i18n="online_status">Online</th>
                    <th data-i18n="policy">Policy</th>
                    <th data-i18n="actions">Actions</th>
                </tr>
                </thead>
                <tbody>
                <?php foreach ($rows as $row): ?>
                    <?php
                    $licenseId = (string)$row['license_id'];
                    $modulesJson = json_encode((array)($row['modules_map'] ?? []), JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
                    $policyJson = json_encode((array)($row['policy'] ?? []), JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
                    ?>
                    <?php $policy = is_array($row['policy'] ?? null) ? $row['policy'] : ['system_disabled' => false, 'disabled_pages' => []]; ?>
                    <tr data-license-row="<?= nitg_v2_h($licenseId) ?>">
                        <td><code><?= nitg_v2_h($licenseId) ?></code></td>
                        <td><code><?= nitg_v2_h((string)$row['request_id']) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['activation_id'] ?? '-')) ?></code></td>
                        <td><?= nitg_v2_h((string)$row['customer_name']) ?><br><small><?= nitg_v2_h((string)$row['school_name']) ?></small></td>
                        <td><?= nitg_v2_h((string)$row['edition']) ?></td>
                        <td><span data-cell="status" class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)($row['effective_status'] ?? 'active'))) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)($row['effective_status'] ?? 'active'))) ?>"><?= nitg_v2_h((string)($row['effective_status'] ?? 'active')) ?></span></td>
                        <td data-cell="validity"><?= nitg_v2_h((string)$row['valid_from']) ?><br><?= nitg_v2_h((string)$row['expires_at']) ?></td>
                        <td data-cell="remaining"><?= nitg_v2_h((string)($row['remaining_days'] ?? '-')) ?></td>
                        <td data-cell="modules">
                            <div class="dv2-module-badges">
                                <?php foreach ((array)($row['modules_map'] ?? []) as $moduleCode => $enabled): ?>
                                    <?php if ($enabled): ?><span class="badge badge-neutral"><?= nitg_v2_h((string)$moduleCode) ?></span><?php endif; ?>
                                <?php endforeach; ?>
                            </div>
                        </td>
                        <td data-cell="limits"><?= 'students=' . (int)$row['max_students'] . ' users=' . (int)$row['max_users'] . ' branches=' . (int)$row['max_branches'] ?></td>
                        <td data-cell="last_seen"><?= nitg_v2_h((string)($row['last_seen_at'] ?? '-')) ?></td>
                        <td><span data-cell="online" class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)($row['online_status'] ?? 'offline'))) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)($row['online_status'] ?? 'offline'))) ?>"><?= nitg_v2_h((string)($row['online_status'] ?? 'offline')) ?></span></td>
                        <td data-cell="policy">
                            <?php if (!empty($policy['system_disabled'])): ?>
                                <span class="badge badge-danger" data-i18n="system_disabled">System Disabled</span>
                            <?php elseif (!empty($policy['disabled_pages'])): ?>
                                <span class="badge badge-warning" data-i18n="pages_partially_disabled">Pages Disabled</span>
                            <?php else: ?>
                                <span class="badge badge-success" data-i18n="policy_ok">Policy OK</span>
                            <?php endif; ?>
                        </td>
                        <td>
                            <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>" data-i18n="view">View</a>
                            <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/heartbeats?license_id=<?= rawurlencode($licenseId) ?>" data-i18n="view_heartbeats">Heartbeats</a>
                            <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/events?license_id=<?= rawurlencode($licenseId) ?>" data-i18n="view_events">Events</a>
                            <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>/control" data-i18n="license_control_center">Control</a>
                            <button type="button" class="dv2-btn dv2-btn-ghost dv2-btn-xs js-open-action-modal" data-target="renewModal" data-license-id="<?= nitg_v2_h($licenseId) ?>" data-i18n="renew">Renew</button>
                            <button type="button" class="dv2-btn dv2-btn-warning dv2-btn-xs js-open-action-modal" data-target="suspendModal" data-license-id="<?= nitg_v2_h($licenseId) ?>" data-i18n="suspend">Suspend</button>
                            <button type="button" class="dv2-btn dv2-btn-danger dv2-btn-xs js-open-action-modal" data-target="revokeModal" data-license-id="<?= nitg_v2_h($licenseId) ?>" data-i18n="revoke">Revoke</button>
                            <button type="button" class="dv2-btn dv2-btn-ghost dv2-btn-xs js-open-action-modal" data-target="reissueModal" data-license-id="<?= nitg_v2_h($licenseId) ?>" data-i18n="reissue">Reissue</button>
                        </td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>

    <?= nitg_v2_render_license_action_modals($pendingRequests, $csrfToken) ?>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_license_details(array $details, string $tab, string $csrfToken): string
{
    $license = $details['license'];
    $metadata = $details['metadata'];
    $pendingRequests = $details['pending_requests'];
    $trustedDevice = is_array($details['trusted_device'] ?? null) ? $details['trusted_device'] : null;
    $cloneAlerts = is_array($details['clone_alerts'] ?? null) ? $details['clone_alerts'] : [];

    $tabs = [
        'overview' => 'overview',
        'live_status' => 'live_status',
        'remote_control' => 'remote_control',
        'real_pages_control' => 'real_pages_control',
        'real_modules_control' => 'real_modules_control',
        'limits' => 'limits',
        'heartbeats' => 'heartbeats',
        'events' => 'events',
        'raw_payload' => 'raw_payload',
    ];

    $aliases = [
        'modules' => 'real_modules_control',
        'activation' => 'live_status',
        'raw' => 'raw_payload',
        'raw_signed_payload' => 'raw_payload',
    ];
    if (isset($aliases[$tab])) {
        $tab = $aliases[$tab];
    }

    if (!isset($tabs[$tab])) {
        $tab = 'overview';
    }

    $bundle = nitg_license_bundle_from_license_row($license);
    $policyData = is_array($license['policy'] ?? null) ? $license['policy'] : [];
    $modulePolicies = is_array($policyData['modules'] ?? null) ? $policyData['modules'] : [];
    $pagePolicies = is_array($policyData['pages'] ?? null) ? $policyData['pages'] : [];

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head dv2-head-wrap">
            <div>
                <h2><span data-i18n="license_id">License ID</span>: <code><?= nitg_v2_h((string)$license['license_id']) ?></code></h2>
                <p><strong><?= nitg_v2_h((string)$license['customer_name']) ?></strong> / <?= nitg_v2_h((string)$license['school_name']) ?></p>
                <p>
                    <span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)($license['effective_status'] ?? 'active'))) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)($license['effective_status'] ?? 'active'))) ?>"><?= nitg_v2_h((string)($license['effective_status'] ?? 'active')) ?></span>
                    <span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)($license['online_status'] ?? 'offline'))) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)($license['online_status'] ?? 'offline'))) ?>"><?= nitg_v2_h((string)($license['online_status'] ?? 'offline')) ?></span>
                    <?php if (!empty($policyData['system_disabled'])): ?>
                        <span class="badge badge-danger" data-i18n="system_disabled">System Disabled</span>
                    <?php elseif (!empty($policyData['disabled_pages'])): ?>
                        <span class="badge badge-warning" data-i18n="pages_partially_disabled">Pages Disabled</span>
                    <?php endif; ?>
                </p>
            </div>
            <div class="dv2-inline-actions">
                <button type="button" class="dv2-btn dv2-btn-primary js-open-action-modal" data-target="renewModal" data-license-id="<?= nitg_v2_h((string)$license['license_id']) ?>" data-i18n="renew">Renew</button>
                <a class="dv2-btn dv2-btn-ghost" href="/dashboard/licenses/<?= rawurlencode((string)$license['license_id']) ?>/control" data-i18n="license_control_center">Control Center</a>
                <button type="button" class="dv2-btn dv2-btn-warning js-open-action-modal" data-target="suspendModal" data-license-id="<?= nitg_v2_h((string)$license['license_id']) ?>" data-i18n="suspend">Suspend</button>
                <button type="button" class="dv2-btn dv2-btn-danger js-open-action-modal" data-target="revokeModal" data-license-id="<?= nitg_v2_h((string)$license['license_id']) ?>" data-i18n="revoke">Revoke</button>
                <button type="button" class="dv2-btn dv2-btn-ghost js-open-action-modal" data-target="reissueModal" data-license-id="<?= nitg_v2_h((string)$license['license_id']) ?>" data-i18n="reissue">Reissue</button>
            </div>
        </header>

        <nav class="dv2-tabs">
            <?php foreach ($tabs as $tabKey => $labelKey): ?>
                <a class="dv2-tab<?= $tab === $tabKey ? ' active' : '' ?>" href="/dashboard/licenses/<?= rawurlencode((string)$license['license_id']) ?>?tab=<?= nitg_v2_h($tabKey) ?>" data-i18n="<?= nitg_v2_h($labelKey) ?>"><?= nitg_v2_h(ucwords(str_replace('_', ' ', $labelKey))) ?></a>
            <?php endforeach; ?>
        </nav>

        <div class="dv2-tab-content">
            <?php if ($tab === 'overview'): ?>
                <dl class="dv2-details-grid">
                    <div><dt data-i18n="request_id">Request ID</dt><dd><code><?= nitg_v2_h((string)$license['request_id']) ?></code></dd></div>
                    <div><dt data-i18n="activation_id">Activation ID</dt><dd><code><?= nitg_v2_h((string)($license['activations'][0]['activation_id'] ?? '-')) ?></code></dd></div>
                    <div><dt data-i18n="edition">Edition</dt><dd><?= nitg_v2_h((string)$license['edition']) ?></dd></div>
                    <div><dt data-i18n="valid_from">Valid From</dt><dd><?= nitg_v2_h((string)$license['valid_from']) ?></dd></div>
                    <div><dt data-i18n="expires_at">Expires At</dt><dd><?= nitg_v2_h((string)$license['expires_at']) ?></dd></div>
                    <div><dt data-i18n="remaining_days">Remaining Days</dt><dd><?= nitg_v2_h((string)($license['remaining_days'] ?? '-')) ?></dd></div>
                    <div><dt data-i18n="created_at">Created At</dt><dd><?= nitg_v2_h((string)$license['created_at']) ?></dd></div>
                    <div><dt data-i18n="updated_at">Updated At</dt><dd><?= nitg_v2_h((string)$license['updated_at']) ?></dd></div>
                    <div><dt data-i18n="last_seen_at">Last Seen</dt><dd><?= nitg_v2_h((string)($license['last_seen_at'] ?? '-')) ?></dd></div>
                </dl>
            <?php elseif ($tab === 'live_status'): ?>
                <dl class="dv2-details-grid">
                    <div><dt data-i18n="online_status">Online Status</dt><dd><span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)($license['online_status'] ?? 'offline'))) ?>" data-i18n="<?= nitg_v2_h(nitg_v2_status_label_key((string)($license['online_status'] ?? 'offline'))) ?>"><?= nitg_v2_h((string)($license['online_status'] ?? 'offline')) ?></span></dd></div>
                    <div><dt data-i18n="last_seen_at">Last Seen</dt><dd><?= nitg_v2_h((string)($license['last_seen_at'] ?? '-')) ?></dd></div>
                    <div><dt data-i18n="app_version">App Version</dt><dd><?= nitg_v2_h((string)($license['heartbeats'][0]['app_version'] ?? '-')) ?></dd></div>
                    <div><dt data-i18n="hostname">Hostname</dt><dd><?= nitg_v2_h((string)($details['request']['hostname'] ?? '-')) ?></dd></div>
                    <div><dt data-i18n="machine_type">Machine Type</dt><dd><?= nitg_v2_h((string)($details['request']['machine_type'] ?? '-')) ?></dd></div>
                    <div><dt data-i18n="ip_address">IP</dt><dd><?= nitg_v2_h((string)($details['request']['request_ip'] ?? '-')) ?></dd></div>
                    <div><dt data-i18n="hardware_fingerprint">Hardware Fingerprint</dt><dd><code><?= nitg_v2_h((string)$license['hardware_fingerprint']) ?></code></dd></div>
                    <div><dt data-i18n="activation_id">Activation ID</dt><dd><code><?= nitg_v2_h((string)($license['activations'][0]['activation_id'] ?? '-')) ?></code></dd></div>
                    <div><dt data-i18n="request_id">Request ID</dt><dd><code><?= nitg_v2_h((string)$license['request_id']) ?></code></dd></div>
                </dl>
                <label data-i18n="metadata">Metadata</label>
                <textarea readonly><?= nitg_v2_h((string)json_encode($metadata, JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)) ?></textarea>
            <?php elseif ($tab === 'real_pages_control'): ?>
                <p class="dv2-muted" data-i18n="real_pages_control">Real Pages Control</p>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead><tr><th data-i18n="page_key">Page</th><th data-i18n="route_path">Route</th><th data-i18n="status">Status</th><th data-i18n="developer_message_ar">Message AR</th><th data-i18n="developer_message_en">Message EN</th></tr></thead>
                        <tbody>
                        <?php if ($pagePolicies === []): ?>
                            <tr><td colspan="5" class="dv2-muted" data-i18n="no_page_policies_configured">No page policies configured yet.</td></tr>
                        <?php endif; ?>
                        <?php foreach ($pagePolicies as $pageKey => $row): ?>
                            <?php $enabled = !is_array($row) || !array_key_exists('enabled', $row) || !empty($row['enabled']); ?>
                            <tr>
                                <td><code><?= nitg_v2_h((string)$pageKey) ?></code></td>
                                <td><code><?= nitg_v2_h((string)($row['route_path'] ?? '-')) ?></code></td>
                                <td><span class="<?= $enabled ? 'badge badge-success' : 'badge badge-danger' ?>"><?= $enabled ? 'ENABLED' : 'DISABLED' ?></span></td>
                                <td><?= nitg_v2_h((string)($row['developer_message_ar'] ?? '')) ?></td>
                                <td><?= nitg_v2_h((string)($row['developer_message_en'] ?? '')) ?></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>
                <p><a class="dv2-btn dv2-btn-primary" href="/dashboard/licenses/<?= rawurlencode((string)$license['license_id']) ?>/control" data-i18n="open_control_center">Open Control Center</a></p>
            <?php elseif ($tab === 'real_modules_control'): ?>
                <p class="dv2-muted" data-i18n="real_modules_control">Real Modules Control</p>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead><tr><th data-i18n="module_key">Module</th><th data-i18n="status">Status</th><th data-i18n="developer_message_ar">Message AR</th><th data-i18n="developer_message_en">Message EN</th></tr></thead>
                        <tbody>
                        <?php if ($modulePolicies === []): ?>
                            <tr><td colspan="4" class="dv2-muted" data-i18n="no_module_policies_configured">No module policies configured yet.</td></tr>
                        <?php endif; ?>
                        <?php foreach ($modulePolicies as $moduleKey => $row): ?>
                            <?php $enabled = !is_array($row) || !array_key_exists('enabled', $row) || !empty($row['enabled']); ?>
                            <tr>
                                <td><code><?= nitg_v2_h((string)$moduleKey) ?></code></td>
                                <td><span class="<?= $enabled ? 'badge badge-success' : 'badge badge-danger' ?>"><?= $enabled ? 'ENABLED' : 'DISABLED' ?></span></td>
                                <td><?= nitg_v2_h((string)($row['developer_message_ar'] ?? '')) ?></td>
                                <td><?= nitg_v2_h((string)($row['developer_message_en'] ?? '')) ?></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>
                <p><a class="dv2-btn dv2-btn-primary" href="/dashboard/licenses/<?= rawurlencode((string)$license['license_id']) ?>/control" data-i18n="open_control_center">Open Control Center</a></p>
            <?php elseif ($tab === 'limits'): ?>
                <dl class="dv2-details-grid">
                    <div><dt data-i18n="max_students">Max Students</dt><dd><?= (int)$license['max_students'] ?></dd></div>
                    <div><dt data-i18n="max_users">Max Users</dt><dd><?= (int)$license['max_users'] ?></dd></div>
                    <div><dt data-i18n="max_branches">Max Branches</dt><dd><?= (int)$license['max_branches'] ?></dd></div>
                </dl>
                <p class="dv2-inline-note" data-i18n="limits_payload_notice">Stored in license payload - enforcement pending on VM1.</p>
            <?php elseif ($tab === 'heartbeats'): ?>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead><tr><th data-i18n="time">Time</th><th data-i18n="ip_address">IP</th><th data-i18n="status">Status</th><th data-i18n="clone_warning">Clone</th></tr></thead>
                        <tbody>
                        <?php foreach ((array)($license['heartbeats'] ?? []) as $heartbeat): ?>
                            <tr>
                                <td><?= nitg_v2_h((string)$heartbeat['created_at']) ?></td>
                                <td><?= nitg_v2_h((string)$heartbeat['request_ip']) ?></td>
                                <td><span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)$heartbeat['status'])) ?>"><?= nitg_v2_h((string)$heartbeat['status']) ?></span></td>
                                <td><?= ((int)($heartbeat['clone_alert'] ?? 0) === 1) ? 'YES' : 'NO' ?></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>
            <?php elseif ($tab === 'events'): ?>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead><tr><th data-i18n="time">Time</th><th data-i18n="event_type">Event</th><th data-i18n="message">Message</th></tr></thead>
                        <tbody>
                        <?php foreach ((array)($license['events'] ?? []) as $event): ?>
                            <tr>
                                <td><?= nitg_v2_h((string)$event['created_at']) ?></td>
                                <td><?= nitg_v2_h((string)$event['event_type']) ?></td>
                                <td><?= nitg_v2_h((string)$event['event_message']) ?></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>
            <?php elseif ($tab === 'remote_control'): ?>
                <?php
                $globalStatus = strtolower(trim((string)($policyData['global_status'] ?? 'active')));
                $modulesDisabledCount = 0;
                foreach ($modulePolicies as $modulePolicy) {
                    if (is_array($modulePolicy) && array_key_exists('enabled', $modulePolicy) && !$modulePolicy['enabled']) {
                        $modulesDisabledCount++;
                    }
                }
                $pagesDisabledCount = 0;
                foreach ($pagePolicies as $pagePolicy) {
                    if (is_array($pagePolicy) && array_key_exists('enabled', $pagePolicy) && !$pagePolicy['enabled']) {
                        $pagesDisabledCount++;
                    }
                }
                ?>
                <div class="dv2-details-grid">
                    <div><dt data-i18n="global_system_status">Global System Status</dt><dd><span class="<?= nitg_v2_h(nitg_v2_status_badge_class($globalStatus)) ?>" data-i18n="<?= nitg_v2_h($globalStatus !== '' ? $globalStatus : 'active') ?>"><?= nitg_v2_h($globalStatus !== '' ? $globalStatus : 'active') ?></span></dd></div>
                    <div><dt data-i18n="module_control">Module Control</dt><dd><?= (int)$modulesDisabledCount ?> disabled</dd></div>
                    <div><dt data-i18n="page_control">Page Control</dt><dd><?= (int)$pagesDisabledCount ?> disabled</dd></div>
                </div>
                <label data-i18n="developer_message_ar">Developer Message AR</label>
                <textarea readonly><?= nitg_v2_h((string)($policyData['developer_message_ar'] ?? '')) ?></textarea>
                <label data-i18n="developer_message_en">Developer Message EN</label>
                <textarea readonly><?= nitg_v2_h((string)($policyData['developer_message_en'] ?? '')) ?></textarea>

                <h3 data-i18n="trusted_device_info">Trusted Device Info</h3>
                <?php if ($trustedDevice): ?>
                    <dl class="dv2-details-grid">
                        <div><dt data-i18n="activation_id">Activation ID</dt><dd><code><?= nitg_v2_h((string)($trustedDevice['activation_id'] ?? '-')) ?></code></dd></div>
                        <div><dt data-i18n="hostname">Hostname</dt><dd><?= nitg_v2_h((string)($trustedDevice['trusted_hostname'] ?? '-')) ?></dd></div>
                        <div><dt data-i18n="machine_type">Machine Type</dt><dd><?= nitg_v2_h((string)($trustedDevice['trusted_machine_type'] ?? '-')) ?></dd></div>
                        <div><dt data-i18n="ip_address">First IP</dt><dd><?= nitg_v2_h((string)($trustedDevice['first_seen_ip'] ?? '-')) ?></dd></div>
                        <div><dt data-i18n="ip_address">Last Good IP</dt><dd><?= nitg_v2_h((string)($trustedDevice['last_good_ip'] ?? '-')) ?></dd></div>
                        <div><dt data-i18n="hardware_fingerprint">Trusted HW</dt><dd><code><?= nitg_v2_h(nitg_shorten((string)($trustedDevice['trusted_hardware_fingerprint'] ?? '-'), 28)) ?></code></dd></div>
                    </dl>
                <?php else: ?>
                    <p class="dv2-muted" data-i18n="no_trusted_device_info">No trusted identity recorded yet.</p>
                <?php endif; ?>

                <h3 data-i18n="clone_alerts">Clone Alerts</h3>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead><tr><th data-i18n="time">Time</th><th data-i18n="reason">Reason</th><th data-i18n="severity">Severity</th><th data-i18n="action_taken">Action</th><th data-i18n="ip_address">IP</th></tr></thead>
                        <tbody>
                        <?php if ($cloneAlerts === []): ?>
                            <tr><td colspan="5" class="dv2-muted" data-i18n="no_clone_alerts">No clone alerts recorded.</td></tr>
                        <?php endif; ?>
                        <?php foreach ($cloneAlerts as $alert): ?>
                            <tr>
                                <td><?= nitg_v2_h((string)($alert['created_at'] ?? '-')) ?></td>
                                <td><?= nitg_v2_h((string)($alert['reason'] ?? '-')) ?></td>
                                <td><?= nitg_v2_h((string)($alert['severity'] ?? '-')) ?></td>
                                <td><?= nitg_v2_h((string)($alert['action_taken'] ?? '-')) ?></td>
                                <td><?= nitg_v2_h((string)($alert['observed_ip'] ?? '-')) ?></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>

                <p><a class="dv2-btn dv2-btn-primary" href="/dashboard/licenses/<?= rawurlencode((string)$license['license_id']) ?>/control" data-i18n="open_control_center">Open Control Center</a></p>
            <?php else: ?>
                <textarea readonly><?= nitg_v2_h((string)json_encode($bundle, JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)) ?></textarea>
            <?php endif; ?>
        </div>
    </section>

    <?= nitg_v2_render_license_action_modals($pendingRequests, $csrfToken) ?>
    <?php
    return (string)ob_get_clean();
}


function nitg_v2_render_heartbeats(array $rows, array $filters): string
{
    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head"><h2 data-i18n="heartbeats">Heartbeat Logs</h2></header>

        <form class="dv2-filter-grid" method="get">
            <div><label data-i18n="license_id">License ID</label><input name="license_id" value="<?= nitg_v2_h((string)($filters['license_id'] ?? '')) ?>"></div>
            <div><label data-i18n="customer">Customer</label><input name="customer" value="<?= nitg_v2_h((string)($filters['customer'] ?? '')) ?>"></div>
            <div><label data-i18n="ip_address">IP</label><input name="ip" value="<?= nitg_v2_h((string)($filters['ip'] ?? '')) ?>"></div>
            <div><label data-i18n="status">Status</label><input name="status" value="<?= nitg_v2_h((string)($filters['status'] ?? '')) ?>"></div>
            <div><label data-i18n="date_from">Date From</label><input type="date" name="date_from" value="<?= nitg_v2_h((string)($filters['date_from'] ?? '')) ?>"></div>
            <div><label data-i18n="date_to">Date To</label><input type="date" name="date_to" value="<?= nitg_v2_h((string)($filters['date_to'] ?? '')) ?>"></div>
            <div><label data-i18n="possible_clone_only">Possible Clone Only</label><select name="clone_only"><option value="0" <?= (($filters['clone_only'] ?? '0') === '0') ? 'selected' : '' ?> data-i18n="no">No</option><option value="1" <?= (($filters['clone_only'] ?? '0') === '1') ? 'selected' : '' ?> data-i18n="yes">Yes</option></select></div>
            <div class="dv2-filter-actions"><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button></div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead><tr><th data-i18n="time">Time</th><th data-i18n="license_id">License</th><th data-i18n="activation_id">Activation</th><th data-i18n="customer">Customer</th><th data-i18n="ip_address">IP</th><th data-i18n="app_version">App</th><th data-i18n="hardware_fingerprint">Hardware</th><th data-i18n="status">Status</th><th data-i18n="response">Response</th><th data-i18n="clone_warning">Clone</th></tr></thead>
                <tbody>
                <?php foreach ($rows as $row): ?>
                    <tr>
                        <td><?= nitg_v2_h((string)$row['created_at']) ?></td>
                        <td><code><?= nitg_v2_h((string)($row['public_license_id'] ?? '-')) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['activation_id'] ?? '-')) ?></code></td>
                        <td><?= nitg_v2_h((string)($row['customer_name'] ?? '-')) ?><br><small><?= nitg_v2_h((string)($row['school_name'] ?? '')) ?></small></td>
                        <td><?= nitg_v2_h((string)$row['request_ip']) ?></td>
                        <td><?= nitg_v2_h((string)$row['app_version']) ?></td>
                        <td><code><?= nitg_v2_h((string)$row['hardware_fingerprint_short']) ?></code></td>
                        <td><span class="<?= nitg_v2_h(nitg_v2_status_badge_class((string)$row['status'])) ?>"><?= nitg_v2_h((string)$row['status']) ?></span></td>
                        <td><code><?= nitg_v2_h(nitg_shorten((string)($row['response_json'] ?? '-'), 40)) ?></code></td>
                        <td><?= ((int)($row['clone_alert'] ?? 0) === 1) ? 'YES' : 'NO' ?></td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_customers(array $rows, string $csrfToken, array $filters): string
{
    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head"><h2 data-i18n="customers">Customers</h2></header>

        <form class="dv2-filter-grid" method="get">
            <div><label data-i18n="search">Search</label><input name="search" value="<?= nitg_v2_h((string)($filters['search'] ?? '')) ?>"></div>
            <div class="dv2-filter-actions"><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button></div>
        </form>

        <article class="dv2-subpanel">
            <h3 data-i18n="add_customer">Add Customer</h3>
            <form class="dv2-form-grid js-async-form" method="post" action="/dashboard/api/action">
                <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
                <input type="hidden" name="action" value="save_customer">
                <div><label data-i18n="name">Name</label><input name="customer_name" required></div>
                <div><label data-i18n="school_name">School Name</label><input name="school_name" required></div>
                <div><label data-i18n="phone">Phone</label><input name="phone"></div>
                <div><label data-i18n="email">Email</label><input name="email"></div>
                <div class="full"><label data-i18n="notes">Notes</label><input name="notes"></div>
                <div><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="save">Save</button></div>
            </form>
        </article>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead><tr><th data-i18n="name">Name</th><th data-i18n="school_name">School</th><th data-i18n="phone">Phone</th><th data-i18n="email">Email</th><th data-i18n="licenses">Licenses</th><th data-i18n="status">Status</th><th data-i18n="actions">Actions</th></tr></thead>
                <tbody>
                <?php foreach ($rows as $row): ?>
                    <?php
                    $status = ((int)($row['is_active'] ?? 1) === 1) ? 'active' : 'disabled';
                    ?>
                    <tr>
                        <td><?= nitg_v2_h((string)$row['customer_name']) ?></td>
                        <td><?= nitg_v2_h((string)$row['school_name']) ?></td>
                        <td><?= nitg_v2_h((string)$row['phone']) ?></td>
                        <td><?= nitg_v2_h((string)$row['email']) ?></td>
                        <td><?= (int)($row['licenses_count'] ?? 0) ?></td>
                        <td><span class="<?= nitg_v2_h(nitg_v2_status_badge_class($status)) ?>"><?= nitg_v2_h($status) ?></span></td>
                        <td>
                            <a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/licenses?customer=<?= rawurlencode((string)$row['customer_name']) ?>" data-i18n="view_licenses">Licenses</a>
                            <button class="dv2-btn dv2-btn-ghost dv2-btn-xs js-open-customer-policy"
                                    type="button"
                                    data-customer-id="<?= (int)$row['id'] ?>"
                                    data-customer-name="<?= nitg_v2_h((string)$row['customer_name']) ?>"
                                    data-school-name="<?= nitg_v2_h((string)$row['school_name']) ?>"
                                    data-i18n="policy_control">Policy</button>
                            <button class="dv2-btn dv2-btn-ghost dv2-btn-xs js-open-customer-edit"
                                    type="button"
                                    data-customer-id="<?= (int)$row['id'] ?>"
                                    data-customer-name="<?= nitg_v2_h((string)$row['customer_name']) ?>"
                                    data-school-name="<?= nitg_v2_h((string)$row['school_name']) ?>"
                                    data-phone="<?= nitg_v2_h((string)$row['phone']) ?>"
                                    data-email="<?= nitg_v2_h((string)$row['email']) ?>"
                                    data-notes="<?= nitg_v2_h((string)$row['notes']) ?>"
                                    data-is-active="<?= (int)($row['is_active'] ?? 1) ?>"
                                    data-i18n="edit">Edit</button>
                        </td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>

    <dialog id="customerPolicyModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action" data-confirm-key="confirm_policy_update">
            <header><h3 data-i18n="customer_policy_control">Customer Policy Control</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="apply_customer_policy">
            <input type="hidden" name="customer_id" id="customer_policy_customer_id" value="">
            <p><strong id="customer_policy_title">-</strong></p>

            <label class="dv2-inline-check"><input type="checkbox" id="customer_policy_system_disabled" name="system_disabled" value="1"> <span data-i18n="disable_system_for_customer">Disable full system for selected institution</span></label>
            <label data-i18n="disable_reason">Disable Reason</label>
            <textarea name="system_disabled_reason" id="customer_policy_reason"></textarea>

            <fieldset class="dv2-fieldset">
                <legend data-i18n="disabled_pages">Disabled Pages</legend>
                <?php foreach (nitg_policy_page_codes() as $pageCode): ?>
                    <label class="dv2-inline-check"><input class="js-customer-policy-page" type="checkbox" name="disabled_pages[]" value="<?= nitg_v2_h($pageCode) ?>"> <?= nitg_v2_h($pageCode) ?></label>
                <?php endforeach; ?>
            </fieldset>

            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="customerPolicyModal" data-i18n="cancel">Cancel</button>
                <button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_policy">Apply Policy</button>
            </footer>
        </form>
    </dialog>

    <dialog id="customerEditModal" class="dv2-modal">
        <form class="dv2-modal-card js-async-form" method="post" action="/dashboard/api/action">
            <header><h3 data-i18n="edit_customer">Edit Customer</h3></header>
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="save_customer">
            <input type="hidden" id="customer_id" name="customer_id" value="">
            <div class="dv2-form-grid">
                <div><label data-i18n="name">Name</label><input id="customer_name" name="customer_name" required></div>
                <div><label data-i18n="school_name">School Name</label><input id="school_name" name="school_name" required></div>
                <div><label data-i18n="phone">Phone</label><input id="customer_phone" name="phone"></div>
                <div><label data-i18n="email">Email</label><input id="customer_email" name="email"></div>
                <div class="full"><label data-i18n="notes">Notes</label><input id="customer_notes" name="notes"></div>
                <div><label data-i18n="status">Status</label><select id="customer_active" name="is_active"><option value="1" data-i18n="active">Active</option><option value="0">Disabled</option></select></div>
            </div>
            <footer>
                <button type="button" class="dv2-btn dv2-btn-ghost js-close-modal" data-target="customerEditModal" data-i18n="cancel">Cancel</button>
                <button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="save">Save</button>
            </footer>
        </form>
    </dialog>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_events(array $rows, array $filters): string
{
    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head"><h2 data-i18n="events">Events</h2></header>
        <form class="dv2-filter-grid" method="get">
            <div><label data-i18n="license_id">License ID</label><input name="license_id" value="<?= nitg_v2_h((string)($filters['license_id'] ?? '')) ?>"></div>
            <div><label data-i18n="event_type">Event Type</label><input name="event_type" value="<?= nitg_v2_h((string)($filters['event_type'] ?? '')) ?>"></div>
            <div class="dv2-filter-actions"><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button></div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead><tr><th data-i18n="time">Time</th><th data-i18n="event_type">Event</th><th data-i18n="license_id">License</th><th data-i18n="activation_id">Activation</th><th data-i18n="request_id">Request</th><th data-i18n="developer">Developer</th><th data-i18n="ip_address">IP</th><th data-i18n="message">Message</th></tr></thead>
                <tbody>
                <?php foreach ($rows as $row): ?>
                    <tr>
                        <td><?= nitg_v2_h((string)$row['created_at']) ?></td>
                        <td><?= nitg_v2_h((string)$row['event_type']) ?></td>
                        <td><code><?= nitg_v2_h((string)($row['public_license_id'] ?? '-')) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['activation_id'] ?? '-')) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['public_request_id'] ?? '-')) ?></code></td>
                        <td><?= nitg_v2_h((string)($row['actor_username'] ?? $row['actor_type'])) ?></td>
                        <td><?= nitg_v2_h((string)($row['payload_ip'] ?? '-')) ?></td>
                        <td><?= nitg_v2_h((string)($row['event_message'] ?? '')) ?></td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_settings(string $csrfToken, array $migrationData = []): string
{
    nitg_start_session();
    $timeout = (int)($_SESSION['dev_session_timeout'] ?? NITG_SESSION_TIMEOUT_SECONDS);
    $minutes = (int)max(5, floor($timeout / 60));
    $health = nitg_v2_fetch_health_data();
    $healthBadgeClass = !empty($health['ok']) ? 'badge badge-success' : 'badge badge-danger';
    $healthTextKey = !empty($health['ok']) ? 'up' : 'down';
    $healthText = !empty($health['ok']) ? 'UP' : 'DOWN';
    $migrationRows = is_array($migrationData['rows'] ?? null) ? $migrationData['rows'] : [];
    $defaultUrl = (string)($migrationData['default_url'] ?? 'http://192.192.50.37');
    $customers = is_array($migrationData['customers'] ?? null) ? $migrationData['customers'] : [];

    ob_start();
    ?>
    <section class="dv2-grid-2">
        <article class="dv2-panel">
            <header class="dv2-panel-head"><h2 data-i18n="change_password">Change Password</h2></header>
            <form class="dv2-form-grid js-async-form" method="post" action="/dashboard/api/action">
                <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
                <input type="hidden" name="action" value="change_password">
                <div><label data-i18n="current_password">Current Password</label><input type="password" name="current_password" required></div>
                <div><label data-i18n="new_password">New Password</label><input type="password" name="new_password" required></div>
                <div><label data-i18n="confirm_password">Confirm Password</label><input type="password" name="confirm_password" required></div>
                <div><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="update_password">Update Password</button></div>
            </form>
        </article>

        <article class="dv2-panel">
            <header class="dv2-panel-head"><h2 data-i18n="session_timeout">Session Timeout</h2></header>
            <form class="dv2-form-grid js-async-form" method="post" action="/dashboard/api/action">
                <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
                <input type="hidden" name="action" value="set_session_timeout">
                <div><label data-i18n="session_timeout_minutes">Session Timeout Minutes</label><input type="number" min="5" max="240" name="session_timeout_minutes" value="<?= $minutes ?>" required></div>
                <div><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="save">Save</button></div>
            </form>
            <p><strong data-i18n="server_health">Server Health</strong>: <span class="<?= nitg_v2_h($healthBadgeClass) ?>" data-i18n="<?= nitg_v2_h($healthTextKey) ?>"><?= nitg_v2_h($healthText) ?></span></p>
            <p><a href="/dashboard/health" class="dv2-btn dv2-btn-ghost" data-i18n="open_server_health">Open Server Health</a></p>
            <p class="dv2-muted" data-i18n="license_server_url">License Server URL: <?= nitg_v2_h($defaultUrl) ?></p>
            <p><a href="/dashboard/public-key" class="dv2-btn dv2-btn-ghost" data-i18n="public_key">Public Key</a></p>
        </article>
    </section>

    <section class="dv2-panel">
        <header class="dv2-panel-head">
            <h2>License Server URL Management</h2>
            <p class="dv2-muted">Apply URL migration policy to all licenses, a customer scope, or a specific license.</p>
        </header>
        <form class="dv2-form-grid js-async-form" method="post" action="/dashboard/api/action">
            <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="save_license_server_migration">
            <div>
                <label>Scope</label>
                <select name="scope" required>
                    <option value="global">Apply to All</option>
                    <option value="customer">Apply to Customer</option>
                    <option value="license">Apply to License</option>
                </select>
            </div>
            <div>
                <label>Customer Scope Key (for customer scope)</label>
                <input name="customer_scope_key" list="customerScopeList" placeholder="customer_name">
                <datalist id="customerScopeList">
                    <?php foreach ($customers as $customer): ?>
                        <?php $name = strtolower(trim((string)($customer['customer_name'] ?? ''))); ?>
                        <?php if ($name !== ''): ?>
                            <option value="<?= nitg_v2_h($name) ?>"></option>
                        <?php endif; ?>
                    <?php endforeach; ?>
                </datalist>
            </div>
            <div>
                <label>License ID (for license scope)</label>
                <input name="license_public_id" placeholder="lic_xxxxx">
            </div>
            <div>
                <label>Old URL</label>
                <input name="old_url" value="<?= nitg_v2_h($defaultUrl) ?>" required>
            </div>
            <div>
                <label>New URL</label>
                <input name="new_url" placeholder="http://192.192.50.37" required>
            </div>
            <div>
                <label>Effective From (UTC)</label>
                <input type="datetime-local" name="effective_from">
            </div>
            <div class="full">
                <label>Message AR</label>
                <input name="message_ar" placeholder="تم تحديث عنوان خادم التراخيص">
            </div>
            <div class="full">
                <label>Message EN</label>
                <input name="message_en" placeholder="License server URL has been migrated">
            </div>
            <div class="dv2-inline-actions">
                <label class="dv2-inline-check"><input type="checkbox" name="enabled" value="1" checked> Enabled</label>
                <label class="dv2-inline-check"><input type="checkbox" name="disable_existing" value="1" checked> Disable existing policies in same scope</label>
                <button class="dv2-btn dv2-btn-primary" type="submit">Save Migration Policy</button>
            </div>
        </form>
    </section>

    <section class="dv2-panel">
        <header class="dv2-panel-head"><h2>Existing URL Migration Policies</h2></header>
        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead>
                <tr>
                    <th>ID</th>
                    <th>Scope</th>
                    <th>Target</th>
                    <th>Old URL</th>
                    <th>New URL</th>
                    <th>Effective From</th>
                    <th>Enabled</th>
                    <th>Version</th>
                    <th>Actions</th>
                </tr>
                </thead>
                <tbody>
                <?php if ($migrationRows === []): ?>
                    <tr><td colspan="9" class="dv2-muted">No migration policies yet.</td></tr>
                <?php endif; ?>
                <?php foreach ($migrationRows as $row): ?>
                    <?php
                    $enabled = ((int)($row['enabled'] ?? 0) === 1);
                    $target = (string)($row['license_public_id'] ?? '');
                    if ($target === '') {
                        $target = (string)($row['customer_scope_key'] ?? 'global');
                    }
                    ?>
                    <tr>
                        <td><code><?= (int)($row['id'] ?? 0) ?></code></td>
                        <td><span class="badge badge-neutral"><?= nitg_v2_h((string)($row['scope'] ?? '')) ?></span></td>
                        <td><code><?= nitg_v2_h($target) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['old_url'] ?? '')) ?></code></td>
                        <td><code><?= nitg_v2_h((string)($row['new_url'] ?? '')) ?></code></td>
                        <td><?= nitg_v2_h((string)($row['effective_from'] ?? '')) ?></td>
                        <td><span class="<?= $enabled ? 'badge badge-success' : 'badge badge-muted' ?>"><?= $enabled ? 'Enabled' : 'Disabled' ?></span></td>
                        <td><?= (int)($row['policy_version'] ?? 0) ?></td>
                        <td>
                            <form class="js-async-form" method="post" action="/dashboard/api/action" style="display:inline-block">
                                <input type="hidden" name="csrf_token" value="<?= nitg_v2_h($csrfToken) ?>">
                                <input type="hidden" name="action" value="toggle_license_server_migration">
                                <input type="hidden" name="migration_id" value="<?= (int)($row['id'] ?? 0) ?>">
                                <input type="hidden" name="enabled" value="<?= $enabled ? '0' : '1' ?>">
                                <button class="dv2-btn dv2-btn-ghost dv2-btn-xs" type="submit"><?= $enabled ? 'Disable' : 'Enable' ?></button>
                            </form>
                        </td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_public_key(): string
{
    $key = nitg_v2_fetch_public_key_content();

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head"><h2 data-i18n="public_key_integration">Public Key / Integration</h2></header>
        <p><a class="dv2-btn dv2-btn-primary" href="/dashboard/public-key/download" data-i18n="download_public_key">Download Public Key</a></p>
        <label data-i18n="public_key_content">Public Key Content</label>
        <textarea readonly><?= nitg_v2_h($key) ?></textarea>

        <label data-i18n="sample_client_config">Sample Client Config</label>
        <textarea readonly>LICENSE_SERVER_URL=http://192.192.50.37
LICENSE_PUBLIC_KEY_FILE=/etc/v3/license/public.key
LICENSE_FILE=/var/lib/v3/license/license.nitg</textarea>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_render_health(array $health): string
{
    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head"><h2 data-i18n="server_health">Server Health</h2></header>
        <div class="dv2-kpi-grid single-row">
            <?= nitg_v2_card('total_requests', (string)($health['total_requests'] ?? 0), '📥') ?>
            <?= nitg_v2_card('total_licenses', (string)($health['total_licenses'] ?? 0), '📄') ?>
            <?= nitg_v2_card('heartbeats_last_24h', (string)($health['heartbeats_24h'] ?? 0), '📡') ?>
            <?= nitg_v2_card('server_health', !empty($health['ok']) ? 'OK' : 'DOWN', '💓') ?>
        </div>
        <textarea readonly><?= nitg_v2_h((string)json_encode($health, JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)) ?></textarea>
    </section>
    <?php
    return (string)ob_get_clean();
}

function nitg_v2_download_public_key(): void
{
    if (!is_file(NITG_PUBLIC_KEY_PATH)) {
        http_response_code(404);
        echo 'Public key not found.';
        exit;
    }

    $content = (string)file_get_contents(NITG_PUBLIC_KEY_PATH);
    header('Content-Type: application/octet-stream');
    header('Content-Disposition: attachment; filename="nitg_license_public.key"');
    header('Content-Length: ' . strlen($content));
    echo $content;
    exit;
}

function nitg_v2_handle_api_route(string $path, array $user): bool
{
    $method = strtoupper((string)($_SERVER['REQUEST_METHOD'] ?? 'GET'));

    if ($path === '/dashboard/api/action' && $method === 'POST') {
        try {
            $result = nitg_v2_handle_action($_POST, $user);
            if (!array_key_exists('success', $result)) {
                $result['success'] = !empty($result['ok']);
            }
            if (!array_key_exists('ok', $result)) {
                $result['ok'] = !empty($result['success']);
            }
            nitg_json_response($result, 200);
        } catch (Throwable $e) {
            $rawMessage = trim((string)$e->getMessage());
            $statusCode = 422;
            $errorCode = 'DASHBOARD_ACTION_FAILED';
            $message = $rawMessage !== '' ? $rawMessage : 'Operation failed.';

            if (stripos($message, 'csrf') !== false) {
                $statusCode = 419;
                $errorCode = 'INVALID_CSRF';
                $message = 'Security token expired. Please refresh and try again.';
            } elseif (stripos($message, 'session') !== false || stripos($message, 'Invalid user session') !== false) {
                $statusCode = 401;
                $errorCode = 'SESSION_EXPIRED';
                $message = 'Session expired. Please login again.';
            }

            nitg_json_response([
                'success' => false,
                'ok' => false,
                'message' => $message,
                'error_code' => $errorCode,
                'csrf_token' => nitg_csrf_token(),
            ], $statusCode);
        }
        return true;
    }

    if ($path === '/dashboard/api/live' && $method === 'GET') {
        $filters = [
            'search' => nitg_v2_query('search'),
            'online_filter' => nitg_v2_query('online_filter', 'all'),
        ];

        $rows = nitg_v2_fetch_live_appliances($filters);
        nitg_json_response(['success' => true, 'ok' => true, 'message' => 'Live appliances loaded.', 'rows' => $rows]);
        return true;
    }

    if ($path === '/dashboard/api/ping' && $method === 'GET') {
        nitg_json_response([
            'success' => true,
            'ok' => true,
            'message' => 'Session alive.',
            'data' => [
                'server_time' => nitg_now_iso8601(),
                'csrf_token' => nitg_csrf_token(),
            ],
        ], 200);
        return true;
    }

    return false;
}

function nitg_v2_handle_routes(string $path): bool
{
    if ($path === '/dashboard-v2' || str_starts_with($path, '/dashboard-v2/')) {
        $target = '/dashboard' . substr($path, strlen('/dashboard-v2'));
        if ($target === '/dashboard') {
            nitg_redirect('/dashboard');
        }
        nitg_redirect($target);
    }

    if ($path === '/' && nitg_current_user()) {
        nitg_redirect('/dashboard');
    }

    $legacyMap = [
        '/requests/pending' => '/dashboard/pending',
        '/requests/rejected' => '/dashboard/events?event_type=request_rejected',
        '/licenses' => '/dashboard/licenses',
        '/heartbeats' => '/dashboard/heartbeats',
        '/customers' => '/dashboard/customers',
        '/events' => '/dashboard/events',
        '/alerts/clones' => '/dashboard/live',
        '/public-key' => '/dashboard/public-key',
        '/public-key/download' => '/dashboard/public-key/download',
        '/server-health' => '/dashboard/health',
        '/change-password' => '/dashboard/settings',
    ];

    if (isset($legacyMap[$path])) {
        nitg_redirect($legacyMap[$path]);
    }

    if (preg_match('#^/licenses/([^/]+)$#', $path, $m)) {
        nitg_redirect('/dashboard/licenses/' . rawurlencode(rawurldecode((string)$m[1])));
    }

    if (!(($path === '/dashboard') || str_starts_with($path, '/dashboard/'))) {
        return false;
    }

    if (str_starts_with($path, '/dashboard/api/')) {
        $apiUser = nitg_current_user();
        if (!$apiUser) {
            nitg_json_response([
                'success' => false,
                'ok' => false,
                'message' => 'Session expired. Please login again.',
                'error_code' => 'SESSION_EXPIRED',
            ], 401);
        }

        if (nitg_v2_handle_api_route($path, $apiUser)) {
            return true;
        }
    }

    $user = nitg_current_user();
    if (!$user) {
        nitg_redirect('/login');
    }

    if ($path === '/dashboard/public-key/download') {
        nitg_v2_download_public_key();
        return true;
    }

    $csrf = nitg_csrf_token();

    $titleKey = 'dashboard';
    $titleText = 'Dashboard';
    $contentHtml = '';
    $autoRefresh = 0;

    if ($path === '/dashboard') {
        $titleKey = 'dashboard';
        $titleText = 'Dashboard';
        $autoRefresh = 15;
        $contentHtml = nitg_v2_render_home(nitg_v2_fetch_dashboard_home_data());
    } elseif ($path === '/dashboard/live') {
        $titleKey = 'live_appliances';
        $titleText = 'Live Appliances';
        $autoRefresh = 10;
        $filters = [
            'search' => nitg_v2_query('search'),
            'online_filter' => nitg_v2_query('online_filter', 'all'),
        ];
        $contentHtml = nitg_v2_render_live(nitg_v2_fetch_live_appliances($filters), $filters, nitg_v2_fetch_clone_alerts_page_data());
    } elseif ($path === '/dashboard/pending') {
        $titleKey = 'pending_requests';
        $titleText = 'Pending Requests';
        $autoRefresh = 10;
        $filters = [
            'search' => nitg_v2_query('search'),
            'machine_type' => nitg_v2_query('machine_type'),
            'date_from' => nitg_v2_query('date_from'),
            'date_to' => nitg_v2_query('date_to'),
        ];
        $contentHtml = nitg_v2_render_pending(nitg_v2_fetch_pending_page_data($filters), $filters, $csrf);
    } elseif ($path === '/dashboard/licenses') {
        $titleKey = 'licenses';
        $titleText = 'Licenses';
        $filters = [
            'search' => nitg_v2_query('search'),
            'status' => nitg_v2_query('status'),
            'customer' => nitg_v2_query('customer'),
            'module' => nitg_v2_query('module'),
            'expiry_from' => nitg_v2_query('expiry_from'),
            'expiry_to' => nitg_v2_query('expiry_to'),
            'online_status' => nitg_v2_query('online_status', 'all'),
        ];
        $contentHtml = nitg_v2_render_licenses(nitg_v2_fetch_licenses_page_data($filters), $filters, $csrf);
    } elseif ($path === '/dashboard/control') {
        $titleKey = 'license_control';
        $titleText = 'License Control';
        $filters = [
            'search' => nitg_v2_query('search'),
            'status' => nitg_v2_query('status'),
            'customer' => nitg_v2_query('customer'),
            'module' => nitg_v2_query('module'),
            'expiry_from' => nitg_v2_query('expiry_from'),
            'expiry_to' => nitg_v2_query('expiry_to'),
            'online_status' => nitg_v2_query('online_status', 'all'),
        ];
        $contentHtml = nitg_v2_render_licenses(nitg_v2_fetch_licenses_page_data($filters), $filters, $csrf);
    } elseif ($path === '/dashboard/modules') {
        $titleKey = 'real_modules';
        $titleText = 'Real Modules';
        $filters = [
            'search' => nitg_v2_query('search'),
            'blockable' => nitg_v2_query('blockable'),
        ];
        $contentHtml = nitg_v2_render_modules_catalog_page(nitg_v2_fetch_modules_page_data($filters), $filters, $csrf);
    } elseif ($path === '/dashboard/pages') {
        $titleKey = 'real_pages';
        $titleText = 'Real Pages';
        $filters = [
            'search' => nitg_v2_query('search'),
            'module' => nitg_v2_query('module'),
            'blockable' => nitg_v2_query('blockable'),
            'sensitive' => nitg_v2_query('sensitive'),
            'confidence' => nitg_v2_query('confidence'),
        ];
        $contentHtml = nitg_v2_render_pages_catalog_page(nitg_v2_fetch_pages_page_data($filters), $filters);
    } elseif (preg_match('#^/dashboard/licenses/([^/]+)/control$#', $path, $m)) {
        $licenseId = rawurldecode((string)$m[1]);
        $titleKey = 'license_control_center';
        $titleText = 'License Control Center';
        $controlData = nitg_v2_fetch_license_control_page_data($licenseId);
        if (!$controlData) {
            $contentHtml = '<section class="dv2-panel"><h2 data-i18n="not_found">Not Found</h2></section>';
        } else {
            $contentHtml = nitg_v2_render_license_control_center($controlData, $csrf);
        }
    } elseif (preg_match('#^/dashboard/licenses/([^/]+)$#', $path, $m)) {
        $licenseId = rawurldecode((string)$m[1]);
        $titleKey = 'license_details';
        $titleText = 'License Details';
        $details = nitg_v2_fetch_license_details_page_data($licenseId);
        if (!$details) {
            $contentHtml = '<section class="dv2-panel"><h2 data-i18n="not_found">Not Found</h2></section>';
        } else {
            $contentHtml = nitg_v2_render_license_details($details, nitg_v2_query('tab', 'overview'), $csrf);
        }
    } elseif ($path === '/dashboard/heartbeats') {
        $titleKey = 'heartbeats';
        $titleText = 'Heartbeat Logs';
        $filters = [
            'license_id' => nitg_v2_query('license_id'),
            'customer' => nitg_v2_query('customer'),
            'ip' => nitg_v2_query('ip'),
            'status' => nitg_v2_query('status'),
            'date_from' => nitg_v2_query('date_from'),
            'date_to' => nitg_v2_query('date_to'),
            'clone_only' => nitg_v2_query('clone_only', '0'),
        ];
        $contentHtml = nitg_v2_render_heartbeats(nitg_v2_fetch_heartbeats_page_data($filters), $filters);
    } elseif ($path === '/dashboard/customers') {
        $titleKey = 'customers';
        $titleText = 'Customers';
        $filters = ['search' => nitg_v2_query('search')];
        $contentHtml = nitg_v2_render_customers(nitg_v2_fetch_customers_page_data($filters), $csrf, $filters);
    } elseif ($path === '/dashboard/events') {
        $titleKey = 'events';
        $titleText = 'Events / Audit Log';
        $filters = [
            'license_id' => nitg_v2_query('license_id'),
            'event_type' => nitg_v2_query('event_type'),
        ];
        $contentHtml = nitg_v2_render_events(nitg_v2_fetch_events_page_data($filters), $filters);
    } elseif ($path === '/dashboard/settings') {
        $titleKey = 'settings';
        $titleText = 'Settings';
        $contentHtml = nitg_v2_render_settings($csrf, nitg_v2_fetch_license_server_migration_page_data([
            'scope' => nitg_v2_query('scope'),
            'search' => nitg_v2_query('search'),
        ]));
    } elseif ($path === '/dashboard/public-key') {
        $titleKey = 'public_key';
        $titleText = 'Public Key';
        $contentHtml = nitg_v2_render_public_key();
    } elseif ($path === '/dashboard/health') {
        $titleKey = 'server_health';
        $titleText = 'Server Health';
        $contentHtml = nitg_v2_render_health(nitg_v2_fetch_health_data());
    } else {
        http_response_code(404);
        $titleKey = 'not_found';
        $titleText = 'Not Found';
        $contentHtml = '<section class="dv2-panel"><h2 data-i18n="not_found">Not Found</h2></section>';
    }

    nitg_v2_render_layout($titleKey, $contentHtml, $user, $path, [
        'title_text' => $titleText,
        'auto_refresh' => $autoRefresh,
        'page_class' => 'dashboard-main',
        'flash' => nitg_flash_get(),
    ]);

    return true;
}
