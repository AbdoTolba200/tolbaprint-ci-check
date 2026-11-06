<?php

declare(strict_types=1);

require_once __DIR__ . '/../app/bootstrap.php';
require_once __DIR__ . '/../app/schema.php';
require_once __DIR__ . '/../app/signing.php';
require_once __DIR__ . '/../app/license_service.php';
require_once __DIR__ . '/../app/dashboard_service.php';
require_once __DIR__ . '/../app/policy_service.php';
require_once __DIR__ . '/../app/dashboard_v2_service.php';
require_once __DIR__ . '/../app/dashboard_v2_views.php';
require_once __DIR__ . '/../app/dashboard_policy_views.php';
require_once __DIR__ . '/../app/auth.php';

nitg_run_migrations(nitg_db());
nitg_ensure_dashboard_schema();
nitg_policy_ensure_schema();
try {
    nitg_policy_auto_import_inventory_if_needed();
} catch (Throwable $e) {
    error_log('Policy inventory auto-import skipped: ' . $e->getMessage());
}

function nitg_all_request_data(): array
{
    $json = nitg_read_json_body();
    if (!empty($json)) {
        return $json;
    }

    if (!empty($_POST)) {
        return $_POST;
    }

    return [];
}

function nitg_query(string $key, string $default = ''): string
{
    $value = $_GET[$key] ?? $default;
    return trim((string)$value);
}

function nitg_safe_redirect_target(string $fallback = '/dashboard'): string
{
    $target = trim((string)($_POST['redirect_to'] ?? $_GET['redirect_to'] ?? ''));
    if ($target === '' || !str_starts_with($target, '/')) {
        return $fallback;
    }

    return $target;
}

function nitg_status_badge_class(string $status): string
{
    $status = strtolower(trim($status));
    return match ($status) {
        'approved', 'active', 'accepted', 'valid' => 'badge-ok',
        'pending' => 'badge-pending',
        'rejected', 'revoked', 'invalid_license', 'invalid', 'expired' => 'badge-bad',
        'suspended' => 'badge-warn',
        default => 'badge-muted',
    };
}

function nitg_nav_items(): array
{
    return [
        '/dashboard' => ['label' => 'Dashboard Home', 'icon' => 'home'],
        '/requests/pending' => ['label' => 'Pending Requests', 'icon' => 'clock'],
        '/licenses' => ['label' => 'Approved Licenses', 'icon' => 'license'],
        '/requests/rejected' => ['label' => 'Rejected Requests', 'icon' => 'x'],
        '/customers' => ['label' => 'Customers', 'icon' => 'users'],
        '/heartbeats' => ['label' => 'Heartbeat Logs', 'icon' => 'pulse'],
        '/events' => ['label' => 'License Events', 'icon' => 'list'],
        '/alerts/clones' => ['label' => 'Clone Detection', 'icon' => 'alert'],
        '/public-key' => ['label' => 'Public Key Page', 'icon' => 'key'],
        '/server-health' => ['label' => 'Server Health', 'icon' => 'server'],
        '/change-password' => ['label' => 'Change Password', 'icon' => 'lock'],
    ];
}

function nitg_is_active_nav(string $currentPath, string $navPath): bool
{
    if ($currentPath === $navPath) {
        return true;
    }

    return $navPath !== '/dashboard' && str_starts_with($currentPath, $navPath . '/');
}

function nitg_render_layout(string $title, string $contentHtml, ?array $user, string $currentPath, ?array $flash = null, bool $autoRefresh = false): void
{
    $titleEscaped = nitg_h($title);
    $username = $user ? nitg_h((string)$user['username']) : '';
    $navItems = nitg_nav_items();

    $flashHtml = '';
    if ($flash) {
        $type = trim((string)($flash['type'] ?? 'info'));
        $class = 'flash-info';
        if ($type === 'success') {
            $class = 'flash-success';
        } elseif ($type === 'error') {
            $class = 'flash-error';
        }
        $flashHtml = '<div class="flash ' . $class . '">' . nitg_h((string)($flash['message'] ?? '')) . '</div>';
    }

    echo '<!doctype html>';
    echo '<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">';
    echo '<title>' . $titleEscaped . '</title>';
    echo '<style>
:root{
  --bg:#f5f5f1;
  --surface:#ffffff;
  --surface-soft:#f3efe7;
  --line:#d7d0c2;
  --text:#1f1b15;
  --muted:#706452;
  --primary:#0b5d5b;
  --primary-strong:#084442;
  --accent:#cf6a32;
  --danger:#9f2a2a;
  --warn:#8d6a0a;
  --ok:#22633b;
  --shadow:0 10px 28px rgba(16,20,24,.08);
}
*{box-sizing:border-box}
body{margin:0;background:radial-gradient(circle at 0% 0%,#faf7f0 0,#f5f5f1 58%);color:var(--text);font-family:"Trebuchet MS","Segoe UI",Tahoma,sans-serif}
a{color:inherit}
.app{display:flex;min-height:100vh}
.sidebar{width:280px;background:linear-gradient(180deg,#0e3d4f 0%,#10242f 100%);color:#f3f6f8;padding:18px 14px;position:sticky;top:0;height:100vh;overflow:auto}
.brand{font-size:18px;font-weight:800;letter-spacing:.2px;margin-bottom:8px}
.brand-sub{font-size:12px;color:#adc8d6;margin-bottom:18px}
.nav{display:flex;flex-direction:column;gap:7px}
.nav a{padding:10px 12px;border-radius:10px;text-decoration:none;color:#e6eef3;font-size:14px;border:1px solid transparent;display:block}
.nav a:hover{background:rgba(255,255,255,.06)}
.nav a.active{background:rgba(255,255,255,.14);border-color:rgba(255,255,255,.2)}
.sidebar-footer{margin-top:20px;padding-top:14px;border-top:1px solid rgba(255,255,255,.15);font-size:12px;color:#b4c9d6}
.main{flex:1;display:flex;flex-direction:column;min-width:0}
.topbar{padding:16px 22px;background:rgba(255,255,255,.8);backdrop-filter:blur(6px);border-bottom:1px solid var(--line);display:flex;justify-content:space-between;align-items:center;gap:12px;position:sticky;top:0;z-index:5}
.top-title{font-size:20px;font-weight:800;color:var(--primary-strong)}
.top-meta{font-size:13px;color:var(--muted)}
.main-content{padding:22px}
.cards{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));gap:12px}
.card{background:var(--surface);border:1px solid var(--line);border-radius:14px;padding:15px;box-shadow:var(--shadow);margin-bottom:14px}
.kpi .num{font-size:28px;font-weight:800;color:var(--primary-strong)}
.kpi .label{font-size:12px;color:var(--muted);margin-top:5px}
h2,h3{margin:.2rem 0 .65rem}
h2{font-size:22px}
h3{font-size:18px}
.muted{color:var(--muted);font-size:13px}
.toolbar{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:10px}
.form-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px}
.form-grid-2{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}
.form-grid-3{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px}
@media (max-width:1200px){.cards{grid-template-columns:repeat(3,minmax(0,1fr))}.form-grid{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media (max-width:920px){.app{display:block}.sidebar{position:relative;height:auto;width:100%}.main{width:100%}.cards{grid-template-columns:repeat(2,minmax(0,1fr))}.form-grid,.form-grid-2,.form-grid-3{grid-template-columns:1fr}}
@media (max-width:640px){.cards{grid-template-columns:1fr}.topbar{padding:12px}.main-content{padding:12px}}
label{display:block;font-size:12px;color:var(--muted);margin-bottom:5px}
input,select,textarea{width:100%;padding:9px 10px;border:1px solid #cfc5b6;border-radius:9px;background:#fff;color:var(--text)}
textarea{min-height:86px;resize:vertical}
button,.btn{display:inline-block;border:1px solid transparent;border-radius:10px;padding:9px 13px;font-weight:700;text-decoration:none;cursor:pointer;font-size:13px}
.btn-primary{background:var(--primary);color:#fff}
.btn-primary:hover{background:var(--primary-strong)}
.btn-danger{background:var(--danger);color:#fff}
.btn-warn{background:#a4711d;color:#fff}
.btn-soft{background:var(--surface-soft);border-color:#d9cfbd;color:#3c3025}
.btn-link{background:transparent;border-color:#d3c8b6;color:#2d2d2d}
.btn-mini{padding:6px 9px;font-size:12px}
.table-wrap{overflow:auto}
.table{width:100%;border-collapse:collapse;font-size:13px}
.table th,.table td{border-bottom:1px solid #e8dfd1;padding:8px;text-align:left;vertical-align:top}
.table th{background:#f8f4eb;color:#5a4f3f;position:sticky;top:0}
.badge{display:inline-flex;align-items:center;gap:5px;padding:3px 8px;border-radius:999px;font-size:11px;font-weight:800}
.badge-ok{background:#def6e6;color:#165d31}
.badge-pending{background:#fff3c9;color:#71550a}
.badge-bad{background:#fde1e1;color:#8d1e1e}
.badge-warn{background:#ffe9c7;color:#8a5a06}
.badge-muted{background:#e6e6e6;color:#444}
.flash{border-radius:11px;padding:11px 13px;margin-bottom:12px;font-weight:700}
.flash-success{background:#def6e6;color:#155b2f}
.flash-error{background:#fde0e0;color:#8a2121}
.flash-info{background:#dff2ff;color:#0c4e68}
code{font-family:Consolas,"Liberation Mono",monospace;font-size:12px;background:#f0ece5;padding:2px 6px;border-radius:7px}
.details-card{background:#fcfbf8;border:1px dashed #cfbfaa;padding:10px;border-radius:11px;margin-top:8px}
.modules{display:flex;flex-wrap:wrap;gap:6px}
.modules .m{padding:2px 7px;border-radius:999px;background:#eef7ff;color:#0a4061;font-size:11px;font-weight:700}
.tab-nav{display:flex;flex-wrap:wrap;gap:6px;margin-bottom:10px}
.tab-nav a{padding:8px 11px;border:1px solid #d8cdbb;border-radius:9px;text-decoration:none;color:#4f4030;background:#fff}
.tab-nav a.active{background:#f2e8d8;border-color:#c8b59a;font-weight:700}
.copy-btn{border:1px solid #ccbda6;background:#fff4e6;color:#634218;border-radius:8px;padding:4px 7px;font-size:11px;cursor:pointer}
footer.page-foot{margin-top:16px;color:#8f826f;font-size:12px;text-align:center}
</style>';
    $bodyAttr = $autoRefresh ? ' data-auto-refresh="1"' : '';
    echo '</head><body' . $bodyAttr . '>';

    if (!$user) {
        echo '<div class="main-content" style="max-width:960px;margin:0 auto">' . $flashHtml . $contentHtml . '</div>';
        echo '</body></html>';
        return;
    }

    echo '<div class="app">';
    echo '<aside class="sidebar">';
    echo '<div class="brand">NITG License Server</div>';
    echo '<div class="brand-sub">Developer Dashboard Upgrade</div>';
    echo '<nav class="nav">';
    foreach ($navItems as $path => $item) {
        $active = nitg_is_active_nav($currentPath, $path) ? ' active' : '';
        echo '<a class="' . trim($active) . '" href="' . nitg_h($path) . '">' . nitg_h($item['label']) . '</a>';
    }
    echo '</nav>';
    echo '<div class="sidebar-footer">';
    echo '<div>Logged in: <strong>' . $username . '</strong></div>';
    echo '<div style="margin-top:8px"><a class="btn btn-soft btn-mini" href="/logout">Logout</a></div>';
    echo '</div>';
    echo '</aside>';

    echo '<main class="main">';
    echo '<div class="topbar"><div><div class="top-title">' . $titleEscaped . '</div><div class="top-meta">Server Time: ' . nitg_h(nitg_now_iso8601()) . '</div></div>';
    echo '<div class="top-meta">API URL: <code>http://192.192.50.37</code></div></div>';
    echo '<div class="main-content">' . $flashHtml . $contentHtml . '<footer class="page-foot">NITG License Server Dashboard</footer></div>';
    echo '</main></div>';

    echo '<script>
(function(){
  document.querySelectorAll("[data-confirm]").forEach(function(el){
    el.addEventListener("submit", function(e){
      var msg = el.getAttribute("data-confirm") || "Are you sure?";
      if(!window.confirm(msg)){ e.preventDefault(); }
    });
  });

  document.querySelectorAll("[data-copy]").forEach(function(btn){
    btn.addEventListener("click", function(){
      var text = btn.getAttribute("data-copy") || "";
      navigator.clipboard.writeText(text).then(function(){
        btn.textContent = "Copied";
        setTimeout(function(){ btn.textContent = "Copy"; }, 1200);
      });
    });
  });

  var autoRefresh = document.body.getAttribute("data-auto-refresh");
  if(autoRefresh === "1"){
    setTimeout(function(){ window.location.reload(); }, 10000);
  }
})();
</script>';

    echo '</body></html>';
}

function nitg_html_modules(array $modules): string
{
    $html = '<div class="modules">';
    foreach ($modules as $module => $enabled) {
        if ($enabled) {
            $html .= '<span class="m">' . nitg_h((string)$module) . '</span>';
        }
    }
    $html .= '</div>';
    return $html;
}

function nitg_render_dashboard_home(): string
{
    $kpi = nitg_dashboard_kpis();
    $events = nitg_fetch_recent_events(10);

    $html = '<div class="cards">';
    $cards = [
        ['Pending Requests', (string)$kpi['pending']],
        ['Approved Licenses', (string)$kpi['approved']],
        ['Rejected Requests', (string)$kpi['rejected']],
        ['Active Licenses', (string)$kpi['active']],
        ['Expired Licenses', (string)$kpi['expired']],
        ['Revoked/Suspended', (string)$kpi['revoked_suspended']],
        ['Heartbeats 24h', (string)$kpi['heartbeats_24h']],
        ['Possible Clone Alerts', (string)$kpi['clone_alerts']],
        ['Server Status', $kpi['server_status'] ? 'ONLINE' : 'OFFLINE'],
        ['Server Time', (string)$kpi['server_time']],
    ];

    foreach ($cards as [$label, $num]) {
        $html .= '<div class="card kpi"><div class="num">' . nitg_h((string)$num) . '</div><div class="label">' . nitg_h((string)$label) . '</div></div>';
    }
    $html .= '</div>';

    $html .= '<div class="card"><h3>Latest 10 Events</h3>';
    if (!$events) {
        $html .= '<p class="muted">No events yet.</p>';
    } else {
        $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>Time</th><th>Event</th><th>License</th><th>Request</th><th>Actor</th><th>Message</th></tr></thead><tbody>';
        foreach ($events as $event) {
            $actor = trim((string)($event['actor_username'] ?? ''));
            if ($actor === '') {
                $actor = (string)($event['actor_type'] ?? 'system');
            }
            $html .= '<tr>'
                . '<td>' . nitg_h((string)$event['created_at']) . '</td>'
                . '<td><span class="badge ' . nitg_status_badge_class((string)$event['event_type']) . '">' . nitg_h((string)$event['event_type']) . '</span></td>'
                . '<td>' . nitg_h((string)($event['public_license_id'] ?? '-')) . '</td>'
                . '<td>' . nitg_h((string)($event['public_request_id'] ?? '-')) . '</td>'
                . '<td>' . nitg_h($actor) . '</td>'
                . '<td>' . nitg_h((string)($event['event_message'] ?? '')) . '</td>'
                . '</tr>';
        }
        $html .= '</tbody></table></div>';
    }
    $html .= '</div>';

    return $html;
}

function nitg_pending_filters_form(array $filters): string
{
    $html = '<form method="get" class="card">';
    $html .= '<input type="hidden" name="auto" value="' . nitg_h((string)($filters['auto'] ?? '1')) . '">';
    $html .= '<div class="form-grid">'
        . '<div><label>Search</label><input name="search" value="' . nitg_h((string)($filters['search'] ?? '')) . '"></div>'
        . '<div><label>Product</label><input name="product" value="' . nitg_h((string)($filters['product'] ?? '')) . '"></div>'
        . '<div><label>Machine Type</label><input name="machine_type" value="' . nitg_h((string)($filters['machine_type'] ?? '')) . '"></div>'
        . '<div><label>Date From</label><input type="date" name="date_from" value="' . nitg_h((string)($filters['date_from'] ?? '')) . '"></div>'
        . '<div><label>Date To</label><input type="date" name="date_to" value="' . nitg_h((string)($filters['date_to'] ?? '')) . '"></div>'
        . '<div><label>Auto Refresh</label><select name="auto"><option value="1"' . (((string)($filters['auto'] ?? '1') === '1') ? ' selected' : '') . '>Every 10s</option><option value="0"' . (((string)($filters['auto'] ?? '1') === '0') ? ' selected' : '') . '>Off</option></select></div>'
        . '<div style="display:flex;align-items:flex-end"><button class="btn btn-primary" type="submit">Apply Filters</button></div>'
        . '</div>';
    $html .= '</form>';
    return $html;
}

function nitg_render_pending_requests(array $filters): string
{
    $rows = nitg_fetch_pending_requests($filters);
    $csrf = nitg_csrf_token();
    $today = gmdate('Y-m-d');
    $oneYear = gmdate('Y-m-d', strtotime('+365 days'));

    $html = nitg_pending_filters_form($filters);
    $html .= '<div class="card"><h3>Pending Activation Requests</h3>';
    if (!$rows) {
        $html .= '<p class="muted">No pending requests found.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>request_id</th><th>product</th><th>app_version</th><th>hostname</th><th>machine_type</th><th>hardware_fingerprint</th><th>client_ip</th><th>created_at</th><th>Actions</th></tr></thead><tbody>';
    foreach ($rows as $row) {
        $requestId = (string)$row['request_id'];
        $fingerprint = (string)$row['hardware_fingerprint'];
        $html .= '<tr>'
            . '<td><code>' . nitg_h($requestId) . '</code></td>'
            . '<td>' . nitg_h((string)$row['product_code']) . '</td>'
            . '<td>' . nitg_h((string)$row['app_version']) . '</td>'
            . '<td>' . nitg_h((string)$row['hostname']) . '</td>'
            . '<td>' . nitg_h((string)$row['machine_type']) . '</td>'
            . '<td><code>' . nitg_h(nitg_shorten($fingerprint, 22)) . '</code> <button type="button" class="copy-btn" data-copy="' . nitg_h($fingerprint) . '">Copy</button></td>'
            . '<td>' . nitg_h((string)$row['request_ip']) . '</td>'
            . '<td>' . nitg_h((string)$row['created_at']) . '</td>'
            . '<td>'
            . '<details><summary class="btn btn-soft btn-mini">View Details</summary>'
            . '<div class="details-card"><label>Metadata</label><textarea readonly>' . nitg_h(json_encode($row['metadata'], JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE)) . '</textarea></div></details>'
            . '<details><summary class="btn btn-primary btn-mini" style="margin-top:6px">Approve</summary>'
            . '<form method="post" class="details-card">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="approve_request">'
            . '<input type="hidden" name="request_id" value="' . nitg_h($requestId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses">'
            . '<div class="form-grid-3">'
            . '<div><label>customer_name</label><input name="customer_name" required></div>'
            . '<div><label>school_name</label><input name="school_name" required></div>'
            . '<div><label>edition</label><input name="edition" value="enterprise" required></div>'
            . '<div><label>valid_from</label><input type="date" name="valid_from" value="' . nitg_h($today) . '" required></div>'
            . '<div><label>expires_at</label><input type="date" name="expires_at" value="' . nitg_h($oneYear) . '" required></div>'
            . '<div><label>duration shortcut</label><select name="duration_shortcut"><option value="custom">Custom</option><option value="trial_7">Trial 7 days</option><option value="month_1">1 Month</option><option value="month_3">3 Months</option><option value="month_6">6 Months</option><option value="year_1">1 Year</option></select></div>'
            . '<div><label>max_students</label><input type="number" min="0" name="max_students" value="2000" required></div>'
            . '<div><label>max_users</label><input type="number" min="0" name="max_users" value="100" required></div>'
            . '<div><label>max_branches</label><input type="number" min="0" name="max_branches" value="5" required></div>'
            . '<div><label>customer phone</label><input name="customer_phone"></div>'
            . '<div><label>customer email</label><input name="customer_email"></div>'
            . '<div><label>notes</label><input name="notes"></div>'
            . '</div>'
            . '<div style="margin-top:8px"><label>Modules</label><div class="modules">';

        foreach (nitg_module_codes() as $module) {
            $html .= '<label style="display:inline-flex;gap:5px;align-items:center;margin-right:8px"><input type="checkbox" name="modules[' . nitg_h($module) . ']" value="1" checked> ' . nitg_h($module) . '</label>';
        }

        $html .= '</div></div><div style="margin-top:8px"><button class="btn btn-primary btn-mini" type="submit">Approve Request</button></div></form></details>'
            . '<details><summary class="btn btn-danger btn-mini" style="margin-top:6px">Reject</summary>'
            . '<form method="post" class="details-card" data-confirm="Reject this request?">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="reject_request">'
            . '<input type="hidden" name="request_id" value="' . nitg_h($requestId) . '">'
            . '<input type="hidden" name="redirect_to" value="/requests/rejected">'
            . '<label>Rejection reason</label><textarea name="rejection_reason" required></textarea>'
            . '<button class="btn btn-danger btn-mini" type="submit">Reject Request</button>'
            . '</form></details>'
            . '</td></tr>';
    }

    $html .= '</tbody></table></div></div>';
    return $html;
}

function nitg_render_rejected_requests(array $filters): string
{
    $rows = nitg_fetch_rejected_requests($filters);
    $html = '<div class="card"><h3>Rejected Requests</h3>';
    $html .= '<form method="get" class="toolbar"><input name="search" placeholder="Search" value="' . nitg_h((string)($filters['search'] ?? '')) . '"><button class="btn btn-primary" type="submit">Filter</button></form>';

    if (!$rows) {
        $html .= '<p class="muted">No rejected requests found.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>request_id</th><th>installation_id</th><th>product</th><th>reason</th><th>rejected_at</th></tr></thead><tbody>';
    foreach ($rows as $row) {
        $html .= '<tr>'
            . '<td><code>' . nitg_h((string)$row['request_id']) . '</code></td>'
            . '<td><code>' . nitg_h((string)$row['installation_id']) . '</code></td>'
            . '<td>' . nitg_h((string)$row['product_code']) . '</td>'
            . '<td>' . nitg_h((string)$row['rejection_reason']) . '</td>'
            . '<td>' . nitg_h((string)$row['rejected_at']) . '</td>'
            . '</tr>';
    }
    $html .= '</tbody></table></div></div>';
    return $html;
}

function nitg_render_licenses_page(array $filters): string
{
    $rows = nitg_fetch_approved_licenses($filters);
    $csrf = nitg_csrf_token();
    $pendingOptions = nitg_pending_request_options();

    $html = '<div class="card"><h3>Approved Licenses</h3>';
    $html .= '<form method="get" class="form-grid">'
        . '<div><label>Search</label><input name="search" value="' . nitg_h((string)($filters['search'] ?? '')) . '"></div>'
        . '<div><label>Customer</label><input name="customer" value="' . nitg_h((string)($filters['customer'] ?? '')) . '"></div>'
        . '<div><label>School</label><input name="school" value="' . nitg_h((string)($filters['school'] ?? '')) . '"></div>'
        . '<div><label>license_id</label><input name="license_id" value="' . nitg_h((string)($filters['license_id'] ?? '')) . '"></div>'
        . '<div><label>request_id</label><input name="request_id" value="' . nitg_h((string)($filters['request_id'] ?? '')) . '"></div>'
        . '<div><label>Status</label><select name="status"><option value="">All</option><option value="active"' . ((($filters['status'] ?? '') === 'active') ? ' selected' : '') . '>active</option><option value="expired"' . ((($filters['status'] ?? '') === 'expired') ? ' selected' : '') . '>expired</option><option value="revoked"' . ((($filters['status'] ?? '') === 'revoked') ? ' selected' : '') . '>revoked</option><option value="suspended"' . ((($filters['status'] ?? '') === 'suspended') ? ' selected' : '') . '>suspended</option></select></div>'
        . '<div><label>Expiry From</label><input type="date" name="expiry_from" value="' . nitg_h((string)($filters['expiry_from'] ?? '')) . '"></div>'
        . '<div><label>Expiry To</label><input type="date" name="expiry_to" value="' . nitg_h((string)($filters['expiry_to'] ?? '')) . '"></div>'
        . '<div><label>Module</label><select name="module"><option value="">All modules</option>';

    foreach (nitg_module_codes() as $module) {
        $sel = (($filters['module'] ?? '') === $module) ? ' selected' : '';
        $html .= '<option value="' . nitg_h($module) . '"' . $sel . '>' . nitg_h($module) . '</option>';
    }

    $html .= '</select></div><div style="display:flex;align-items:flex-end"><button class="btn btn-primary" type="submit">Apply Filters</button></div>';
    $html .= '</form>';

    if (!$rows) {
        $html .= '<p class="muted">No licenses found.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>license_id</th><th>request_id</th><th>activation_id</th><th>customer/school</th><th>edition</th><th>status</th><th>validity</th><th>remaining</th><th>limits</th><th>modules</th><th>last_seen</th><th>actions</th></tr></thead><tbody>';

    foreach ($rows as $row) {
        $licenseId = (string)$row['license_id'];
        $status = (string)($row['effective_status'] ?? 'active');
        $limits = 'students=' . (int)$row['max_students'] . ' users=' . (int)$row['max_users'] . ' branches=' . (int)$row['max_branches'];
        $remaining = $row['remaining_days'] === null ? '-' : (string)$row['remaining_days'];

        $html .= '<tr>'
            . '<td><code>' . nitg_h($licenseId) . '</code></td>'
            . '<td><code>' . nitg_h((string)$row['request_id']) . '</code></td>'
            . '<td><code>' . nitg_h((string)($row['activation_id'] ?? '-')) . '</code></td>'
            . '<td><strong>' . nitg_h((string)$row['customer_name']) . '</strong><br><span class="muted">' . nitg_h((string)$row['school_name']) . '</span></td>'
            . '<td>' . nitg_h((string)$row['edition']) . '</td>'
            . '<td><span class="badge ' . nitg_status_badge_class($status) . '">' . nitg_h($status) . '</span></td>'
            . '<td>' . nitg_h((string)$row['valid_from']) . '<br>' . nitg_h((string)$row['expires_at']) . '</td>'
            . '<td>' . nitg_h($remaining) . '</td>'
            . '<td>' . nitg_h($limits) . '</td>'
            . '<td>' . nitg_html_modules((array)$row['modules_map']) . '</td>'
            . '<td>' . nitg_h((string)($row['last_seen_at'] ?? '-')) . '</td>'
            . '<td>'
            . '<a class="btn btn-link btn-mini" href="/licenses/' . rawurlencode($licenseId) . '">View</a> '
            . '<a class="btn btn-link btn-mini" href="/heartbeats?license_id=' . rawurlencode($licenseId) . '">Heartbeats</a> '
            . '<a class="btn btn-link btn-mini" href="/events?license_id=' . rawurlencode($licenseId) . '">Events</a>'
            . '<details><summary class="btn btn-soft btn-mini" style="margin-top:6px">Manage</summary>'
            . '<div class="details-card">'
            . '<form method="post" class="form-grid-3" style="margin-bottom:8px">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="renew_license">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($licenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses/' . rawurlencode($licenseId) . '">'
            . '<div><label>New expires_at</label><input type="date" name="new_expires_at" required></div>'
            . '<div><label>Notes</label><input name="notes"></div>'
            . '<div style="display:flex;align-items:flex-end"><button class="btn btn-primary btn-mini" type="submit">Renew</button></div>'
            . '</form>'
            . '<form method="post" class="form-grid-3">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="edit_limits">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($licenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses/' . rawurlencode($licenseId) . '">'
            . '<div><label>max_students</label><input type="number" min="0" name="max_students" value="' . (int)$row['max_students'] . '" required></div>'
            . '<div><label>max_users</label><input type="number" min="0" name="max_users" value="' . (int)$row['max_users'] . '" required></div>'
            . '<div><label>max_branches</label><input type="number" min="0" name="max_branches" value="' . (int)$row['max_branches'] . '" required></div>'
            . '<div style="grid-column:1/-1"><label>Notes</label><input name="notes"></div>'
            . '<div style="grid-column:1/-1"><button class="btn btn-primary btn-mini" type="submit">Edit Limits</button></div>'
            . '</form>'
            . '<form method="post" class="form-grid-2" style="margin-top:8px" data-confirm="Suspend this license?">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="suspend_license">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($licenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses">'
            . '<div><label>Suspend reason</label><input name="reason" required></div>'
            . '<div style="display:flex;align-items:flex-end"><button class="btn btn-warn btn-mini" type="submit">Suspend</button></div>'
            . '</form>'
            . '<form method="post" class="form-grid-2" style="margin-top:8px" data-confirm="Revoke this license? This is destructive.">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="revoke_license">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($licenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses">'
            . '<div><label>Revoke reason</label><input name="reason" required></div>'
            . '<div style="display:flex;align-items:flex-end"><button class="btn btn-danger btn-mini" type="submit">Revoke</button></div>'
            . '</form>'
            . '<form method="post" class="form-grid-2" style="margin-top:8px" data-confirm="Reissue license to selected pending request?">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="reissue_license">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($licenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses/' . rawurlencode($licenseId) . '">'
            . '<div><label>Pending Request</label><select name="pending_request_id" required><option value="">Select</option>';

        foreach ($pendingOptions as $pending) {
            $opt = (string)$pending['request_id'];
            $label = $opt . ' | ' . (string)($pending['hostname'] ?? '-') . ' | ' . (string)($pending['created_at'] ?? '-');
            $html .= '<option value="' . nitg_h($opt) . '">' . nitg_h($label) . '</option>';
        }

        $html .= '</select></div><div><label>Reason</label><input name="reason" required></div>'
            . '<div style="grid-column:1/-1"><button class="btn btn-soft btn-mini" type="submit">Reissue</button></div>'
            . '</form>'
            . '</div></details>'
            . '</td></tr>';
    }

    $html .= '</tbody></table></div></div>';
    return $html;
}

function nitg_render_license_details(string $publicLicenseId, string $tab): string
{
    $license = nitg_fetch_license_details($publicLicenseId);
    if (!$license) {
        return '<div class="card"><h3>License Not Found</h3></div>';
    }

    $csrf = nitg_csrf_token();
    $modules = (array)($license['modules_map'] ?? []);
    $payload = (array)($license['payload'] ?? []);
    $tab = $tab !== '' ? $tab : 'overview';

    $tabs = [
        'overview' => 'Overview',
        'modules' => 'Modules',
        'limits' => 'Limits',
        'activations' => 'Activations',
        'heartbeats' => 'Heartbeats',
        'events' => 'Events',
        'raw' => 'Raw Signed Payload',
    ];

    $html = '<div class="card"><h2>License Details: <code>' . nitg_h($publicLicenseId) . '</code></h2>';
    $html .= '<div class="form-grid-3">'
        . '<div><label>Request ID</label><code>' . nitg_h((string)$license['request_id']) . '</code></div>'
        . '<div><label>Activation ID</label><code>' . nitg_h((string)($license['activations'][0]['activation_id'] ?? '-')) . '</code></div>'
        . '<div><label>Status</label><span class="badge ' . nitg_status_badge_class((string)$license['effective_status']) . '">' . nitg_h((string)$license['effective_status']) . '</span></div>'
        . '<div><label>Customer</label>' . nitg_h((string)$license['customer_name']) . '</div>'
        . '<div><label>School</label>' . nitg_h((string)$license['school_name']) . '</div>'
        . '<div><label>Edition</label>' . nitg_h((string)$license['edition']) . '</div>'
        . '<div><label>Valid from</label>' . nitg_h((string)$license['valid_from']) . '</div>'
        . '<div><label>Expires at</label>' . nitg_h((string)$license['expires_at']) . '</div>'
        . '<div><label>Remaining days</label>' . nitg_h((string)($license['remaining_days'] ?? '-')) . '</div>'
        . '<div><label>Hardware fingerprint</label><code>' . nitg_h((string)$license['hardware_fingerprint']) . '</code></div>'
        . '<div><label>Last heartbeat</label>' . nitg_h((string)($license['last_seen_at'] ?? '-')) . '</div>'
        . '<div><label>Updated at</label>' . nitg_h((string)$license['updated_at']) . '</div>'
        . '</div>';

    $html .= '<div class="tab-nav">';
    foreach ($tabs as $key => $label) {
        $active = $tab === $key ? ' active' : '';
        $html .= '<a class="' . trim($active) . '" href="/licenses/' . rawurlencode($publicLicenseId) . '?tab=' . rawurlencode($key) . '">' . nitg_h($label) . '</a>';
    }
    $html .= '</div>';

    if ($tab === 'overview') {
        $html .= '<div class="details-card"><h3>Overview</h3>';
        $html .= '<p><strong>Limits:</strong> students=' . (int)$license['max_students'] . ', users=' . (int)$license['max_users'] . ', branches=' . (int)$license['max_branches'] . '</p>';
        $html .= '<p><strong>Modules:</strong> ' . nitg_html_modules($modules) . '</p>';
        $html .= '</div>';
    } elseif ($tab === 'modules') {
        $html .= '<div class="details-card"><h3>Edit Modules</h3><form method="post">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="edit_modules">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($publicLicenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses/' . rawurlencode($publicLicenseId) . '?tab=modules">';

        foreach (nitg_module_codes() as $module) {
            $checked = !empty($modules[$module]) ? ' checked' : '';
            $html .= '<label style="display:flex;gap:8px;align-items:center"><input type="checkbox" name="modules[' . nitg_h($module) . ']" value="1"' . $checked . '> ' . nitg_h($module) . '</label>';
        }

        $html .= '<label style="margin-top:6px">Notes</label><input name="notes">'
            . '<div style="margin-top:8px"><button class="btn btn-primary" type="submit">Save Modules</button></div>'
            . '</form></div>';
    } elseif ($tab === 'limits') {
        $html .= '<div class="details-card"><h3>Edit Limits</h3><form method="post" class="form-grid-3">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="edit_limits">'
            . '<input type="hidden" name="license_id" value="' . nitg_h($publicLicenseId) . '">'
            . '<input type="hidden" name="redirect_to" value="/licenses/' . rawurlencode($publicLicenseId) . '?tab=limits">'
            . '<div><label>max_students</label><input type="number" min="0" name="max_students" value="' . (int)$license['max_students'] . '" required></div>'
            . '<div><label>max_users</label><input type="number" min="0" name="max_users" value="' . (int)$license['max_users'] . '" required></div>'
            . '<div><label>max_branches</label><input type="number" min="0" name="max_branches" value="' . (int)$license['max_branches'] . '" required></div>'
            . '<div style="grid-column:1/-1"><label>Notes</label><input name="notes"></div>'
            . '<div style="grid-column:1/-1"><button class="btn btn-primary" type="submit">Save Limits</button></div>'
            . '</form></div>';
    } elseif ($tab === 'activations') {
        $html .= '<div class="details-card"><h3>Activations</h3>';
        if (empty($license['activations'])) {
            $html .= '<p class="muted">No activations.</p>';
        } else {
            $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>activation_id</th><th>request_id</th><th>installation_id</th><th>hardware_fingerprint</th><th>status</th><th>created_at</th></tr></thead><tbody>';
            foreach ($license['activations'] as $activation) {
                $aid = (string)($activation['activation_id'] ?? '');
                $html .= '<tr><td><a href="/activations/' . rawurlencode($aid) . '"><code>' . nitg_h($aid) . '</code></a></td><td>' . nitg_h((string)$activation['request_id']) . '</td><td>' . nitg_h((string)$activation['installation_id']) . '</td><td><code>' . nitg_h((string)$activation['hardware_fingerprint']) . '</code></td><td>' . nitg_h((string)$activation['status']) . '</td><td>' . nitg_h((string)$activation['created_at']) . '</td></tr>';
            }
            $html .= '</tbody></table></div>';
        }
        $html .= '</div>';
    } elseif ($tab === 'heartbeats') {
        $html .= '<div class="details-card"><h3>Heartbeats</h3>';
        if (empty($license['heartbeats'])) {
            $html .= '<p class="muted">No heartbeat logs.</p>';
        } else {
            $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>time</th><th>ip</th><th>hostname</th><th>status</th><th>clone</th></tr></thead><tbody>';
            foreach ($license['heartbeats'] as $heartbeat) {
                $clone = ((int)($heartbeat['clone_alert'] ?? 0) === 1) ? 'YES' : 'NO';
                $html .= '<tr><td>' . nitg_h((string)$heartbeat['created_at']) . '</td><td>' . nitg_h((string)$heartbeat['request_ip']) . '</td><td>' . nitg_h((string)$heartbeat['hostname']) . '</td><td><span class="badge ' . nitg_status_badge_class((string)$heartbeat['status']) . '">' . nitg_h((string)$heartbeat['status']) . '</span></td><td>' . nitg_h($clone) . '</td></tr>';
            }
            $html .= '</tbody></table></div>';
        }
        $html .= '</div>';
    } elseif ($tab === 'events') {
        $html .= '<div class="details-card"><h3>Events</h3>';
        if (empty($license['events'])) {
            $html .= '<p class="muted">No events.</p>';
        } else {
            $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>time</th><th>event_type</th><th>message</th></tr></thead><tbody>';
            foreach ($license['events'] as $event) {
                $html .= '<tr><td>' . nitg_h((string)$event['created_at']) . '</td><td>' . nitg_h((string)$event['event_type']) . '</td><td>' . nitg_h((string)$event['event_message']) . '</td></tr>';
            }
            $html .= '</tbody></table></div>';
        }
        $html .= '</div>';
    } else {
        $bundle = nitg_license_bundle_from_license_row($license);
        $html .= '<div class="details-card"><h3>Raw Signed Payload</h3><textarea readonly>' . nitg_h(json_encode($bundle, JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)) . '</textarea></div>';
    }

    $html .= '<div class="details-card" style="margin-top:8px"><h3>Actions</h3>'
        . '<form method="post" class="form-grid-2">'
        . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
        . '<input type="hidden" name="action" value="renew_license">'
        . '<input type="hidden" name="license_id" value="' . nitg_h($publicLicenseId) . '">'
        . '<input type="hidden" name="redirect_to" value="/licenses/' . rawurlencode($publicLicenseId) . '">'
        . '<div><label>Renew expires_at</label><input type="date" name="new_expires_at" required></div>'
        . '<div><label>Notes</label><input name="notes"></div>'
        . '<div><button class="btn btn-primary" type="submit">Renew License</button></div>'
        . '</form>'
        . '</div>';

    $html .= '</div>';
    return $html;
}

function nitg_render_activation_details_page(string $activationId): string
{
    $details = nitg_fetch_activation_details($activationId);
    if (!$details) {
        return '<div class="card"><h3>Activation Not Found</h3></div>';
    }

    $html = '<div class="card"><h3>Activation Details: <code>' . nitg_h($activationId) . '</code></h3>';
    $html .= '<div class="form-grid-3">'
        . '<div><label>License</label><a href="/licenses/' . rawurlencode((string)$details['public_license_id']) . '"><code>' . nitg_h((string)$details['public_license_id']) . '</code></a></div>'
        . '<div><label>Request</label><code>' . nitg_h((string)$details['public_request_id']) . '</code></div>'
        . '<div><label>Status</label>' . nitg_h((string)$details['status']) . '</div>'
        . '<div><label>Installation</label><code>' . nitg_h((string)$details['installation_id']) . '</code></div>'
        . '<div><label>Hardware</label><code>' . nitg_h((string)$details['hardware_fingerprint']) . '</code></div>'
        . '<div><label>Created</label>' . nitg_h((string)$details['created_at']) . '</div>'
        . '</div>';
    $html .= '<div class="details-card"><label>Machine Metadata</label><textarea readonly>' . nitg_h(json_encode((array)$details['metadata'], JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)) . '</textarea></div>';
    $html .= '</div>';

    return $html;
}

function nitg_render_heartbeats_page(array $filters): string
{
    $rows = nitg_fetch_heartbeat_logs($filters);
    $html = '<div class="card"><h3>Heartbeat Logs</h3>';
    $html .= '<form method="get" class="form-grid">'
        . '<div><label>license_id</label><input name="license_id" value="' . nitg_h((string)($filters['license_id'] ?? '')) . '"></div>'
        . '<div><label>status</label><input name="status" value="' . nitg_h((string)($filters['status'] ?? '')) . '"></div>'
        . '<div><label>IP</label><input name="ip" value="' . nitg_h((string)($filters['ip'] ?? '')) . '"></div>'
        . '<div><label>Date From</label><input type="date" name="date_from" value="' . nitg_h((string)($filters['date_from'] ?? '')) . '"></div>'
        . '<div><label>Date To</label><input type="date" name="date_to" value="' . nitg_h((string)($filters['date_to'] ?? '')) . '"></div>'
        . '<div><label>Possible Clone Only</label><select name="clone_only"><option value="0"' . ((($filters['clone_only'] ?? '') === '0' || ($filters['clone_only'] ?? '') === '') ? ' selected' : '') . '>No</option><option value="1"' . ((($filters['clone_only'] ?? '') === '1') ? ' selected' : '') . '>Yes</option></select></div>'
        . '<div style="display:flex;align-items:flex-end"><button class="btn btn-primary" type="submit">Filter</button></div>'
        . '</form>';

    if (!$rows) {
        $html .= '<p class="muted">No logs found.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>time</th><th>license_id</th><th>activation_id</th><th>fingerprint</th><th>IP</th><th>app_version</th><th>status</th><th>response</th><th>clone warning</th></tr></thead><tbody>';
    foreach ($rows as $row) {
        $response = trim((string)($row['response_json'] ?? ''));
        if ($response === '') {
            $response = '-';
        }
        $clone = ((int)($row['clone_alert'] ?? 0) === 1) ? 'YES' : 'NO';
        $html .= '<tr>'
            . '<td>' . nitg_h((string)$row['created_at']) . '</td>'
            . '<td><code>' . nitg_h((string)($row['public_license_id'] ?? '-')) . '</code></td>'
            . '<td><code>' . nitg_h((string)($row['activation_id'] ?? '-')) . '</code></td>'
            . '<td><code>' . nitg_h(nitg_shorten((string)$row['hardware_fingerprint'], 22)) . '</code></td>'
            . '<td>' . nitg_h((string)$row['request_ip']) . '</td>'
            . '<td>' . nitg_h((string)$row['app_version']) . '</td>'
            . '<td><span class="badge ' . nitg_status_badge_class((string)$row['status']) . '">' . nitg_h((string)$row['status']) . '</span></td>'
            . '<td><code>' . nitg_h(nitg_shorten($response, 36)) . '</code></td>'
            . '<td>' . nitg_h($clone) . '</td>'
            . '</tr>';
    }
    $html .= '</tbody></table></div></div>';

    return $html;
}

function nitg_render_events_page(array $filters): string
{
    $rows = nitg_fetch_events($filters);
    $html = '<div class="card"><h3>License Events / Audit Log</h3>';
    $html .= '<form method="get" class="form-grid-3">'
        . '<div><label>license_id</label><input name="license_id" value="' . nitg_h((string)($filters['license_id'] ?? '')) . '"></div>'
        . '<div><label>event_type</label><input name="event_type" value="' . nitg_h((string)($filters['event_type'] ?? '')) . '"></div>'
        . '<div style="display:flex;align-items:flex-end"><button class="btn btn-primary" type="submit">Filter</button></div>'
        . '</form>';

    if (!$rows) {
        $html .= '<p class="muted">No events found.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>time</th><th>event</th><th>license</th><th>request</th><th>actor</th><th>message</th><th>payload</th></tr></thead><tbody>';
    foreach ($rows as $row) {
        $actor = trim((string)($row['actor_username'] ?? ''));
        if ($actor === '') {
            $actor = (string)($row['actor_type'] ?? 'system');
        }

        $html .= '<tr>'
            . '<td>' . nitg_h((string)$row['created_at']) . '</td>'
            . '<td><span class="badge ' . nitg_status_badge_class((string)$row['event_type']) . '">' . nitg_h((string)$row['event_type']) . '</span></td>'
            . '<td><code>' . nitg_h((string)($row['public_license_id'] ?? '-')) . '</code></td>'
            . '<td><code>' . nitg_h((string)($row['public_request_id'] ?? '-')) . '</code></td>'
            . '<td>' . nitg_h($actor) . '</td>'
            . '<td>' . nitg_h((string)$row['event_message']) . '</td>'
            . '<td><code>' . nitg_h(nitg_shorten((string)$row['event_payload_json'], 44)) . '</code></td>'
            . '</tr>';
    }
    $html .= '</tbody></table></div></div>';

    return $html;
}

function nitg_render_customers_page(array $filters): string
{
    $rows = nitg_fetch_customers($filters);
    $csrf = nitg_csrf_token();

    $html = '<div class="card"><h3>Customers Management</h3>';
    $html .= '<form method="get" class="toolbar"><input name="search" placeholder="Search customers" value="' . nitg_h((string)($filters['search'] ?? '')) . '"><button class="btn btn-primary" type="submit">Search</button></form>';

    $html .= '<div class="details-card"><h3>Add Customer</h3><form method="post" class="form-grid-3">'
        . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
        . '<input type="hidden" name="action" value="save_customer">'
        . '<input type="hidden" name="redirect_to" value="/customers">'
        . '<div><label>name</label><input name="customer_name" required></div>'
        . '<div><label>school_name</label><input name="school_name" required></div>'
        . '<div><label>phone</label><input name="phone"></div>'
        . '<div><label>email</label><input name="email"></div>'
        . '<div style="grid-column:span 2"><label>notes</label><input name="notes"></div>'
        . '<div><button class="btn btn-primary" type="submit">Add Customer</button></div>'
        . '</form></div>';

    if (!$rows) {
        $html .= '<p class="muted">No customers found.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap" style="margin-top:10px"><table class="table"><thead><tr><th>name</th><th>school</th><th>phone</th><th>email</th><th>licenses</th><th>status</th><th>actions</th></tr></thead><tbody>';
    foreach ($rows as $row) {
        $customerId = (int)$row['id'];
        $active = ((int)$row['is_active'] === 1) ? 'active' : 'disabled';
        $html .= '<tr>'
            . '<td>' . nitg_h((string)$row['customer_name']) . '</td>'
            . '<td>' . nitg_h((string)$row['school_name']) . '</td>'
            . '<td>' . nitg_h((string)$row['phone']) . '</td>'
            . '<td>' . nitg_h((string)$row['email']) . '</td>'
            . '<td>' . (int)$row['licenses_count'] . '</td>'
            . '<td><span class="badge ' . nitg_status_badge_class($active) . '">' . nitg_h($active) . '</span></td>'
            . '<td><details><summary class="btn btn-soft btn-mini">Edit</summary>'
            . '<form method="post" class="details-card form-grid-3">'
            . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
            . '<input type="hidden" name="action" value="save_customer">'
            . '<input type="hidden" name="customer_id" value="' . $customerId . '">'
            . '<input type="hidden" name="redirect_to" value="/customers">'
            . '<div><label>name</label><input name="customer_name" value="' . nitg_h((string)$row['customer_name']) . '" required></div>'
            . '<div><label>school_name</label><input name="school_name" value="' . nitg_h((string)$row['school_name']) . '" required></div>'
            . '<div><label>phone</label><input name="phone" value="' . nitg_h((string)$row['phone']) . '"></div>'
            . '<div><label>email</label><input name="email" value="' . nitg_h((string)$row['email']) . '"></div>'
            . '<div><label>status</label><select name="is_active"><option value="1"' . (((int)$row['is_active'] === 1) ? ' selected' : '') . '>active</option><option value="0"' . (((int)$row['is_active'] === 0) ? ' selected' : '') . '>disabled</option></select></div>'
            . '<div style="grid-column:1/-1"><label>notes</label><input name="notes" value="' . nitg_h((string)$row['notes']) . '"></div>'
            . '<div style="grid-column:1/-1"><button class="btn btn-primary btn-mini" type="submit">Save</button></div>'
            . '</form></details></td>'
            . '</tr>';
    }
    $html .= '</tbody></table></div></div>';

    return $html;
}

function nitg_render_clone_alerts_page(): string
{
    $rows = nitg_fetch_clone_alerts();
    $html = '<div class="card"><h3>Possible Clone Detection</h3>';
    if (!$rows) {
        $html .= '<p class="muted">No clone alerts in the last 7 days.</p></div>';
        return $html;
    }

    $html .= '<div class="table-wrap"><table class="table"><thead><tr><th>license_id</th><th>logs</th><th>distinct_ips</th><th>distinct_fingerprints</th><th>distinct_hosts</th><th>last_seen</th></tr></thead><tbody>';
    foreach ($rows as $row) {
        $html .= '<tr>'
            . '<td><a href="/licenses/' . rawurlencode((string)$row['license_id']) . '"><code>' . nitg_h((string)$row['license_id']) . '</code></a></td>'
            . '<td>' . nitg_h((string)$row['log_count']) . '</td>'
            . '<td>' . nitg_h((string)$row['ip_count']) . '</td>'
            . '<td>' . nitg_h((string)$row['fingerprint_count']) . '</td>'
            . '<td>' . nitg_h((string)$row['host_count']) . '</td>'
            . '<td>' . nitg_h((string)$row['last_seen_at']) . '</td>'
            . '</tr>';
    }
    $html .= '</tbody></table></div></div>';

    return $html;
}

function nitg_render_public_key_page(): string
{
    $publicContent = '';
    if (is_file(NITG_PUBLIC_KEY_PATH)) {
        $publicContent = (string)file_get_contents(NITG_PUBLIC_KEY_PATH);
    }

    $sample = "LICENSE_SERVER_URL=http://192.192.50.37\n"
        . "LICENSE_PUBLIC_KEY_FILE=/etc/v3/license/public.key\n"
        . "LICENSE_FILE=/var/lib/v3/license/license.nitg\n"
        . "LICENSE_HEARTBEAT_INTERVAL_SECONDS=3600\n"
        . "LICENSE_OFFLINE_CONTINUITY=true\n";

    $html = '<div class="card"><h3>Public Key / Integration</h3>';
    $html .= '<p><strong>Public Key Path:</strong> <code>' . nitg_h(NITG_PUBLIC_KEY_PATH) . '</code></p>';
    $html .= '<p><strong>License Server URL:</strong> <code>http://192.192.50.37</code></p>';
    $html .= '<p><a class="btn btn-primary" href="/public-key/download">Download Public Key</a></p>';
    $html .= '<label>Public Key (Read-only)</label><textarea readonly>' . nitg_h($publicContent) . '</textarea>';
    $html .= '<label style="margin-top:10px">Sample Client Config</label><textarea readonly>' . nitg_h($sample) . '</textarea>';
    $html .= '<p class="muted">Private key is never exposed in this dashboard.</p>';
    $html .= '</div>';

    return $html;
}

function nitg_render_server_health_page(): string
{
    $health = [
        'ok' => true,
        'server_time' => nitg_now_iso8601(),
        'product' => NITG_PRODUCT_NAME,
        'db_path' => NITG_DB_PATH,
        'db_exists' => is_file(NITG_DB_PATH),
        'public_key_exists' => is_file(NITG_PUBLIC_KEY_PATH),
        'private_key_exists' => is_file(NITG_PRIVATE_KEY_PATH),
    ];

    $html = '<div class="card"><h3>Server Health</h3>';
    $html .= '<p><strong>Status:</strong> <span class="badge badge-ok">UP</span></p>';
    $html .= '<textarea readonly>' . nitg_h(json_encode($health, JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES)) . '</textarea>';
    $html .= '<p class="muted">API health endpoint remains available at <code>/api/v1/health</code>.</p>';
    $html .= '</div>';

    return $html;
}

function nitg_render_change_password_page(): string
{
    $csrf = nitg_csrf_token();
    $html = '<div class="card" style="max-width:680px">'
        . '<h3>Change Password</h3>'
        . '<form method="post">'
        . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
        . '<input type="hidden" name="action" value="change_password">'
        . '<input type="hidden" name="redirect_to" value="/change-password">'
        . '<label>Current Password</label><input type="password" name="current_password" required>'
        . '<label style="margin-top:8px">New Password</label><input type="password" name="new_password" required>'
        . '<label style="margin-top:8px">Confirm Password</label><input type="password" name="confirm_password" required>'
        . '<p class="muted">At least 8 characters recommended.</p>'
        . '<button class="btn btn-primary" type="submit">Update Password</button>'
        . '</form>'
        . '</div>';

    return $html;
}

function nitg_handle_api(string $path): void
{
    $method = strtoupper((string)($_SERVER['REQUEST_METHOD'] ?? 'GET'));

    if ($path === '/api/v1/health' && $method === 'GET') {
        nitg_json_response([
            'ok' => true,
            'server_time' => nitg_now_iso8601(),
            'product' => NITG_PRODUCT_NAME,
        ]);
    }

    if ($path === '/api/v1/activations/request' && $method === 'POST') {
        try {
            $request = nitg_create_activation_request(nitg_all_request_data());
            nitg_json_response([
                'ok' => true,
                'status' => 'pending',
                'request_id' => $request['request_id'],
            ], 201);
        } catch (InvalidArgumentException $e) {
            nitg_json_response(['ok' => false, 'error' => 'invalid_request', 'message' => $e->getMessage()], 422);
        } catch (Throwable $e) {
            nitg_json_response(['ok' => false, 'error' => 'server_error', 'message' => 'Failed to create activation request.'], 500);
        }
    }

    if (preg_match('#^/api/v1/activations/([^/]+)/status$#', $path, $m) && $method === 'GET') {
        $requestId = (string)$m[1];
        $statusPayload = nitg_get_activation_status_payload($requestId);
        if (!$statusPayload) {
            nitg_json_response(['ok' => false, 'error' => 'not_found', 'message' => 'Request not found.'], 404);
        }

        if ((string)($statusPayload['status'] ?? '') === 'approved' && isset($statusPayload['license_bundle']) && is_array($statusPayload['license_bundle'])) {

            $bundle = $statusPayload['license_bundle'];
            $payload = is_array($bundle['payload'] ?? null) ? $bundle['payload'] : [];
            $publicLicenseId = trim((string)($payload['license_id'] ?? ''));

            $policy = [];
            if ($publicLicenseId !== '') {
                $license = nitg_load_license_by_public_id($publicLicenseId);
                if ($license) {
                    $policy = nitg_license_policy_from_row($license);
                }
            }

            $policyCompact = function_exists('nitg_policy_compact_bundle')
                ? nitg_policy_compact_bundle($policy)
                : (is_array($policy) ? $policy : []);

            // Keep signed license_bundle immutable to preserve ed25519 signature validity.
            $statusPayload['policy'] = $policyCompact;
            $statusPayload['system_disabled'] = !empty($policy['system_disabled']);
            $statusPayload['disabled_pages'] = is_array($policy['disabled_pages'] ?? null) ? array_values($policy['disabled_pages']) : [];
            $statusPayload['policy_version'] = (int)($policyCompact['policy_version'] ?? 1);        }

        nitg_json_response(array_merge(['ok' => true], $statusPayload));
    }

    if ($path === '/api/v1/licenses/heartbeat' && $method === 'POST') {
        try {
            $input = nitg_all_request_data();
            $result = nitg_record_heartbeat($input);
            $result = nitg_enhance_heartbeat_result($input, $result);

            $status = trim((string)($result['status'] ?? 'accepted'));
            $cloneBlocked = ($status === 'clone_blocked');

            $policyCompact = [];
            if (is_array($result['policy'] ?? null)) {
                $policyCompact = $result['policy'];
            }

            if ($policyCompact === []) {
                $policy = [];
                $publicLicenseId = trim((string)($result['license_id'] ?? ''));
                if ($publicLicenseId !== '') {
                    $license = nitg_load_license_by_public_id($publicLicenseId);
                    if ($license) {
                        $policy = nitg_license_policy_from_row($license);
                    }
                }

                $policyCompact = function_exists('nitg_policy_compact_bundle')
                    ? nitg_policy_compact_bundle($policy)
                    : (is_array($policy) ? $policy : []);
            }

            $globalStatus = strtolower(trim((string)($policyCompact['global_status'] ?? 'active')));
            $blockingGlobal = in_array($globalStatus, ['suspended', 'revoked', 'maintenance', 'locked_by_developer'], true);
            if ($blockingGlobal && !$cloneBlocked) {
                $status = $globalStatus;
            }

            $message = trim((string)($result['message'] ?? ''));
            $messageAr = trim((string)($result['message_ar'] ?? ''));
            $messageEn = trim((string)($result['message_en'] ?? ''));
            $reason = trim((string)($result['reason'] ?? ''));

            if ($cloneBlocked) {
                if ($reason === '') {
                    $reason = 'CLONE_DETECTED';
                }
                if ($messageAr === '') {
                    $messageAr = 'تم إيقاف هذه النسخة لاكتشاف استنساخ أو نقل غير مصرح';
                }
                if ($messageEn === '') {
                    $messageEn = 'This copy has been blocked due to clone or unauthorized transfer detection';
                }
                if ($message === '') {
                    $message = $messageEn;
                }
            } elseif ($message === '' && $blockingGlobal) {
                $message = trim((string)($policyCompact['developer_message_ar'] ?? ''));
                if ($message === '') {
                    $message = trim((string)($policyCompact['developer_message_en'] ?? ''));
                }
                if ($message === '') {
                    $message = 'System disabled by developer.';
                }
            }

            $disabledPages = is_array($result['disabled_pages'] ?? null) ? array_values($result['disabled_pages']) : [];

            $response = [
                'success' => !$cloneBlocked,
                'ok' => !$cloneBlocked,
                'status' => $status,
                'reason' => $reason !== '' ? $reason : null,
                'license_id' => $result['license_id'] ?? null,
                'activation_id' => $result['activation_id'] ?? null,
                'expires_at' => $result['expires_at'] ?? null,
                'message' => $message !== '' ? $message : null,
                'message_ar' => $messageAr !== '' ? $messageAr : null,
                'message_en' => $messageEn !== '' ? $messageEn : null,
                'clone_alert' => $result['clone_alert'] ?? false,
                'system_disabled' => $result['system_disabled'] ?? $blockingGlobal,
                'disabled_pages' => $disabledPages,
                'policy' => $policyCompact,
                'policy_update' => $policyCompact,
                'server_time' => nitg_now_iso8601(),
            ];

            nitg_json_response($response);
        } catch (InvalidArgumentException $e) {
            nitg_json_response(['success' => false, 'ok' => false, 'error' => 'invalid_request', 'message' => $e->getMessage()], 422);
        } catch (Throwable $e) {
            nitg_json_response(['success' => false, 'ok' => false, 'error' => 'server_error', 'message' => 'Failed to record heartbeat.'], 500);
        }
    }

    nitg_json_response(['ok' => false, 'success' => false, 'error' => 'not_found', 'message' => 'Endpoint not found.'], 404);
}

$path = nitg_request_path();
if (nitg_is_api_request()) {
    nitg_handle_api($path);
}

nitg_start_session();

if (nitg_v2_handle_routes($path)) {
    exit;
}


if ($path === '/public-key/download') {
    $user = nitg_require_login_user();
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

if ($path === '/logout') {
    nitg_logout_user();
    nitg_redirect('/login');
}

if ($path === '/login') {
    if ($_SERVER['REQUEST_METHOD'] === 'POST') {
        if (!nitg_validate_csrf_from_post()) {
            nitg_flash_set('error', 'Invalid CSRF token.');
            nitg_redirect('/login');
        }

        $username = (string)($_POST['username'] ?? '');
        $password = (string)($_POST['password'] ?? '');
        $login = nitg_try_login_result($username, $password);
        if (!empty($login['ok'])) {
            nitg_flash_set('success', 'Login successful.');
            nitg_redirect('/dashboard');
        }

        nitg_flash_set('error', (string)($login['message'] ?? 'Invalid credentials.'));
        nitg_redirect('/login');
    }

    $csrf = nitg_csrf_token();
    $flash = nitg_flash_get();
    $content = '<div class="card" style="max-width:420px;margin:40px auto">'
        . '<h2>Developer Login</h2>'
        . '<form method="post">'
        . '<input type="hidden" name="csrf_token" value="' . nitg_h($csrf) . '">'
        . '<label>Username</label><input name="username" required autofocus>'
        . '<label style="margin-top:8px">Password</label><input type="password" name="password" required>'
        . '<div style="margin-top:12px"><button class="btn btn-primary" type="submit">Login</button></div>'
        . '</form></div>';

    nitg_render_layout('Developer Login', $content, null, '/login', $flash);
    exit;
}

$user = nitg_require_login_user();

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    nitg_require_post_csrf();

    $action = trim((string)($_POST['action'] ?? ''));
    $redirect = nitg_safe_redirect_target('/dashboard');

    try {
        if ($action === 'approve_request') {
            $requestId = trim((string)($_POST['request_id'] ?? ''));
            $approvalInput = [
                'customer_name' => (string)($_POST['customer_name'] ?? ''),
                'school_name' => (string)($_POST['school_name'] ?? ''),
                'license_duration' => (string)($_POST['license_duration'] ?? ''),
                'valid_from' => (string)($_POST['valid_from'] ?? ''),
                'expires_at' => (string)($_POST['expires_at'] ?? ''),
                'edition' => (string)($_POST['edition'] ?? ''),
                'max_students' => (string)($_POST['max_students'] ?? '0'),
                'max_users' => (string)($_POST['max_users'] ?? '0'),
                'max_branches' => (string)($_POST['max_branches'] ?? '0'),
                'modules' => is_array($_POST['modules'] ?? null) ? $_POST['modules'] : [],
                'duration_shortcut' => (string)($_POST['duration_shortcut'] ?? 'custom'),
                'customer_phone' => (string)($_POST['customer_phone'] ?? ''),
                'customer_email' => (string)($_POST['customer_email'] ?? ''),
                'notes' => (string)($_POST['notes'] ?? ''),
            ];
            $result = nitg_dashboard_approve_request($requestId, (int)$user['id'], $approvalInput);
            $licenseId = (string)($result['license']['license_id'] ?? '');
            nitg_flash_set('success', 'Activation approved successfully' . ($licenseId !== '' ? ' (' . $licenseId . ')' : '') . '.');
            nitg_redirect($redirect);
        }

        if ($action === 'reject_request') {
            $requestId = trim((string)($_POST['request_id'] ?? ''));
            $reason = (string)($_POST['rejection_reason'] ?? '');
            nitg_dashboard_reject_request($requestId, (int)$user['id'], $reason);
            nitg_flash_set('success', 'Request rejected successfully.');
            nitg_redirect($redirect);
        }

        if ($action === 'renew_license') {
            $licenseId = trim((string)($_POST['license_id'] ?? ''));
            nitg_dashboard_renew_license($licenseId, (int)$user['id'], [
                'new_expires_at' => (string)($_POST['new_expires_at'] ?? ''),
                'notes' => (string)($_POST['notes'] ?? ''),
            ]);
            nitg_flash_set('success', 'License renewed and re-signed successfully.');
            nitg_redirect($redirect);
        }

        if ($action === 'edit_modules') {
            $licenseId = trim((string)($_POST['license_id'] ?? ''));
            nitg_dashboard_update_license_modules($licenseId, (int)$user['id'], is_array($_POST['modules'] ?? null) ? $_POST['modules'] : [], (string)($_POST['notes'] ?? ''));
            nitg_flash_set('success', 'License modules updated and re-signed successfully.');
            nitg_redirect($redirect);
        }

        if ($action === 'edit_limits') {
            $licenseId = trim((string)($_POST['license_id'] ?? ''));
            nitg_dashboard_update_license_limits(
                $licenseId,
                (int)$user['id'],
                (int)($_POST['max_students'] ?? 0),
                (int)($_POST['max_users'] ?? 0),
                (int)($_POST['max_branches'] ?? 0),
                (string)($_POST['notes'] ?? '')
            );
            nitg_flash_set('success', 'License limits updated and re-signed successfully.');
            nitg_redirect($redirect);
        }

        if ($action === 'suspend_license') {
            $licenseId = trim((string)($_POST['license_id'] ?? ''));
            nitg_dashboard_suspend_license($licenseId, (int)$user['id'], (string)($_POST['reason'] ?? ''));
            nitg_flash_set('success', 'License suspended.');
            nitg_redirect($redirect);
        }

        if ($action === 'revoke_license') {
            $licenseId = trim((string)($_POST['license_id'] ?? ''));
            nitg_dashboard_revoke_license($licenseId, (int)$user['id'], (string)($_POST['reason'] ?? ''));
            nitg_flash_set('success', 'License revoked.');
            nitg_redirect($redirect);
        }

        if ($action === 'reissue_license') {
            $licenseId = trim((string)($_POST['license_id'] ?? ''));
            nitg_dashboard_reissue_license($licenseId, (int)$user['id'], [
                'pending_request_id' => (string)($_POST['pending_request_id'] ?? ''),
                'reason' => (string)($_POST['reason'] ?? ''),
            ]);
            nitg_flash_set('success', 'License reissued successfully using the selected pending request.');
            nitg_redirect($redirect);
        }

        if ($action === 'save_customer') {
            $customerName = trim((string)($_POST['customer_name'] ?? ''));
            $schoolName = trim((string)($_POST['school_name'] ?? ''));
            $phone = trim((string)($_POST['phone'] ?? ''));
            $email = trim((string)($_POST['email'] ?? ''));
            $notes = trim((string)($_POST['notes'] ?? ''));

            $customerId = (int)($_POST['customer_id'] ?? 0);
            if ($customerId > 0) {
                $pdo = nitg_db();
                $stmt = $pdo->prepare('UPDATE customers SET customer_name = :customer_name, school_name = :school_name, phone = :phone, email = :email, notes = :notes, is_active = :is_active, updated_at = :updated_at WHERE id = :id');
                $stmt->execute([
                    ':customer_name' => $customerName,
                    ':school_name' => $schoolName,
                    ':phone' => $phone !== '' ? $phone : null,
                    ':email' => $email !== '' ? $email : null,
                    ':notes' => $notes !== '' ? $notes : null,
                    ':is_active' => ((int)($_POST['is_active'] ?? 1) === 1) ? 1 : 0,
                    ':updated_at' => nitg_now_db(),
                    ':id' => $customerId,
                ]);
                nitg_record_event(null, null, 'customer_updated', 'Customer record updated.', ['customer_id' => $customerId], 'developer', (int)$user['id']);
            } else {
                $newId = nitg_upsert_customer($customerName, $schoolName, $phone, $email, $notes);
                nitg_record_event(null, null, 'customer_created', 'Customer record created.', ['customer_id' => $newId], 'developer', (int)$user['id']);
            }

            nitg_flash_set('success', 'Customer saved successfully.');
            nitg_redirect($redirect);
        }

        if ($action === 'change_password') {
            $currentPassword = (string)($_POST['current_password'] ?? '');
            $newPassword = (string)($_POST['new_password'] ?? '');
            $confirmPassword = (string)($_POST['confirm_password'] ?? '');

            if (trim($currentPassword) === '' || trim($newPassword) === '' || trim($confirmPassword) === '') {
                throw new RuntimeException('All password fields are required.');
            }
            if (strlen($newPassword) < 8) {
                throw new RuntimeException('New password must be at least 8 characters.');
            }
            if ($newPassword !== $confirmPassword) {
                throw new RuntimeException('New password and confirmation do not match.');
            }

            $changed = nitg_change_password((int)$user['id'], $currentPassword, $newPassword);
            if (empty($changed['ok'])) {
                throw new RuntimeException((string)($changed['error'] ?? 'Failed to change password.'));
            }

            nitg_record_event(null, null, 'password_changed', 'Developer password changed.', ['username' => (string)$user['username']], 'developer', (int)$user['id']);
            nitg_flash_set('success', 'Password changed successfully.');
            nitg_redirect($redirect);
        }

        throw new RuntimeException('Unknown action.');
    } catch (Throwable $e) {
        nitg_flash_set('error', 'Operation failed: ' . $e->getMessage());
        nitg_redirect($redirect);
    }
}

$content = '';
$title = 'Dashboard';
$autoRefresh = false;

if ($path === '/' || $path === '/dashboard') {
    $title = 'Dashboard Home';
    $content = nitg_render_dashboard_home();
} elseif ($path === '/requests/pending') {
    $title = 'Pending Activation Requests';
    $filters = [
        'search' => nitg_query('search'),
        'product' => nitg_query('product'),
        'machine_type' => nitg_query('machine_type'),
        'date_from' => nitg_query('date_from'),
        'date_to' => nitg_query('date_to'),
        'auto' => nitg_query('auto', '1'),
    ];
    $autoRefresh = ($filters['auto'] === '1');    $content = nitg_render_pending_requests($filters);
} elseif ($path === '/requests/rejected') {
    $title = 'Rejected Requests';
    $filters = ['search' => nitg_query('search')];
    $content = nitg_render_rejected_requests($filters);
} elseif ($path === '/licenses') {
    $title = 'Approved Licenses';
    $filters = [
        'search' => nitg_query('search'),
        'customer' => nitg_query('customer'),
        'school' => nitg_query('school'),
        'license_id' => nitg_query('license_id'),
        'request_id' => nitg_query('request_id'),
        'status' => nitg_query('status'),
        'expiry_from' => nitg_query('expiry_from'),
        'expiry_to' => nitg_query('expiry_to'),
        'module' => nitg_query('module'),
    ];
    $content = nitg_render_licenses_page($filters);
} elseif (preg_match('#^/licenses/([^/]+)$#', $path, $m)) {
    $publicLicenseId = rawurldecode((string)$m[1]);
    $title = 'License Details';
    $content = nitg_render_license_details($publicLicenseId, nitg_query('tab', 'overview'));
} elseif (preg_match('#^/activations/([^/]+)$#', $path, $m)) {
    $title = 'Activation Details';
    $content = nitg_render_activation_details_page(rawurldecode((string)$m[1]));
} elseif ($path === '/heartbeats') {
    $title = 'Heartbeat Logs';
    $filters = [
        'license_id' => nitg_query('license_id'),
        'status' => nitg_query('status'),
        'ip' => nitg_query('ip'),
        'date_from' => nitg_query('date_from'),
        'date_to' => nitg_query('date_to'),
        'clone_only' => nitg_query('clone_only', '0'),
    ];
    $content = nitg_render_heartbeats_page($filters);
} elseif ($path === '/events') {
    $title = 'License Events / Audit Log';
    $filters = [
        'license_id' => nitg_query('license_id'),
        'event_type' => nitg_query('event_type'),
    ];
    $content = nitg_render_events_page($filters);
} elseif ($path === '/customers') {
    $title = 'Customers';
    $filters = ['search' => nitg_query('search')];
    $content = nitg_render_customers_page($filters);
} elseif ($path === '/alerts/clones') {
    $title = 'Possible Clone Detection';
    $content = nitg_render_clone_alerts_page();
} elseif ($path === '/public-key') {
    $title = 'Public Key / Integration';
    $content = nitg_render_public_key_page();
} elseif ($path === '/server-health') {
    $title = 'Server Health';
    $content = nitg_render_server_health_page();
} elseif ($path === '/change-password') {
    $title = 'Change Password';
    $content = nitg_render_change_password_page();
} else {
    http_response_code(404);
    $title = 'Not Found';
    $content = '<div class="card"><h3>404</h3><p>Page not found.</p></div>';
}
nitg_render_layout($title, $content, $user, $path, nitg_flash_get(), $autoRefresh);
