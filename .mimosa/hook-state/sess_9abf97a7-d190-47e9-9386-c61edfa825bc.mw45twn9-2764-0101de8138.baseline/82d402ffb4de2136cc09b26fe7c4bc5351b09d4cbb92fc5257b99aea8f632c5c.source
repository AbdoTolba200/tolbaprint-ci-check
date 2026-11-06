<?php

declare(strict_types=1);

function nitg_policy_v2_h(string $value): string
{
    if (function_exists('nitg_v2_h')) {
        return nitg_v2_h($value);
    }
    return nitg_h($value);
}

function nitg_v2_render_modules_catalog_page(array $rows, array $filters, string $csrfToken): string
{
    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head dv2-head-wrap">
            <div>
                <h2 data-i18n="real_modules">Real System Modules</h2>
                <p class="dv2-muted">Only modules imported from VM1 real inventory are listed here.</p>
            </div>
            <form class="js-async-form" method="post" action="/dashboard/api/action">
                <input type="hidden" name="csrf_token" value="<?= nitg_policy_v2_h($csrfToken) ?>">
                <input type="hidden" name="action" value="import_inventory">
                <button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="refresh_inventory">Refresh Inventory</button>
            </form>
        </header>

        <form class="dv2-filter-grid" method="get">
            <div><label data-i18n="search">Search</label><input name="search" value="<?= nitg_policy_v2_h((string)($filters['search'] ?? '')) ?>"></div>
            <div>
                <label data-i18n="blockable">Blockable</label>
                <select name="blockable">
                    <option value="" <?= (($filters['blockable'] ?? '') === '') ? 'selected' : '' ?> data-i18n="all">All</option>
                    <option value="1" <?= (($filters['blockable'] ?? '') === '1') ? 'selected' : '' ?> data-i18n="yes">Yes</option>
                    <option value="0" <?= (($filters['blockable'] ?? '') === '0') ? 'selected' : '' ?> data-i18n="no">No</option>
                </select>
            </div>
            <div class="dv2-filter-actions"><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button></div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead>
                <tr>
                    <th data-i18n="module_key">Module Key</th>
                    <th data-i18n="name_ar">Name AR</th>
                    <th data-i18n="name_en">Name EN</th>
                    <th data-i18n="pages_count">Pages</th>
                    <th data-i18n="blockable">Blockable</th>
                    <th data-i18n="related_pages">Related Pages</th>
                    <th data-i18n="confidence">Confidence</th>
                </tr>
                </thead>
                <tbody>
                <?php if ($rows === []): ?>
                    <tr>
                        <td colspan="7">
                            <div class="empty-state">
                                <div class="icon">🧩</div>
                                <p data-i18n="empty_placeholder">No records yet</p>
                            </div>
                        </td>
                    </tr>
                <?php endif; ?>
                <?php foreach ($rows as $row): ?>
                    <?php
                    $relatedPages = is_array($row['related_pages'] ?? null) ? $row['related_pages'] : [];
                    $blockable = !empty($row['blockable_by_license']);
                    ?>
                    <tr>
                        <td><code><?= nitg_policy_v2_h((string)($row['module_key'] ?? '')) ?></code></td>
                        <td><?= nitg_policy_v2_h((string)($row['name_ar'] ?? '')) ?></td>
                        <td><?= nitg_policy_v2_h((string)($row['name_en'] ?? '')) ?></td>
                        <td><?= (int)($row['pages_count'] ?? 0) ?></td>
                        <td><span class="badge <?= $blockable ? 'badge-success' : 'badge-muted' ?>"><?= $blockable ? 'Yes' : 'No' ?></span></td>
                        <td><code><?= nitg_policy_v2_h(implode(', ', $relatedPages)) ?></code></td>
                        <td><?= nitg_policy_v2_h((string)number_format((float)($row['confidence'] ?? 0), 2)) ?></td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>
    <?php

    return (string)ob_get_clean();
}

function nitg_v2_render_pages_catalog_page(array $rows, array $filters): string
{
    $moduleOptions = [];
    foreach ($rows as $row) {
        $moduleKey = trim((string)($row['module_key'] ?? ''));
        if ($moduleKey !== '') {
            $moduleOptions[$moduleKey] = true;
        }
    }
    ksort($moduleOptions);

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head">
            <h2 data-i18n="real_pages">Real System Pages</h2>
            <p class="dv2-muted">Only pages extracted from VM1 inventory are shown.</p>
        </header>

        <form class="dv2-filter-grid" method="get">
            <div><label data-i18n="search">Search</label><input name="search" value="<?= nitg_policy_v2_h((string)($filters['search'] ?? '')) ?>"></div>
            <div>
                <label data-i18n="module">Module</label>
                <select name="module">
                    <option value="" <?= (($filters['module'] ?? '') === '') ? 'selected' : '' ?> data-i18n="all">All</option>
                    <?php foreach (array_keys($moduleOptions) as $moduleKey): ?>
                        <option value="<?= nitg_policy_v2_h($moduleKey) ?>" <?= (($filters['module'] ?? '') === $moduleKey) ? 'selected' : '' ?>><?= nitg_policy_v2_h($moduleKey) ?></option>
                    <?php endforeach; ?>
                </select>
            </div>
            <div>
                <label data-i18n="blockable">Blockable</label>
                <select name="blockable">
                    <option value="" <?= (($filters['blockable'] ?? '') === '') ? 'selected' : '' ?> data-i18n="all">All</option>
                    <option value="1" <?= (($filters['blockable'] ?? '') === '1') ? 'selected' : '' ?> data-i18n="yes">Yes</option>
                    <option value="0" <?= (($filters['blockable'] ?? '') === '0') ? 'selected' : '' ?> data-i18n="no">No</option>
                </select>
            </div>
            <div>
                <label data-i18n="sensitive">Sensitive</label>
                <select name="sensitive">
                    <option value="" <?= (($filters['sensitive'] ?? '') === '') ? 'selected' : '' ?> data-i18n="all">All</option>
                    <option value="1" <?= (($filters['sensitive'] ?? '') === '1') ? 'selected' : '' ?> data-i18n="yes">Yes</option>
                    <option value="0" <?= (($filters['sensitive'] ?? '') === '0') ? 'selected' : '' ?> data-i18n="no">No</option>
                </select>
            </div>
            <div>
                <label data-i18n="confidence">Min Confidence</label>
                <input type="number" step="0.01" min="0" max="1" name="confidence" value="<?= nitg_policy_v2_h((string)($filters['confidence'] ?? '')) ?>">
            </div>
            <div class="dv2-filter-actions"><button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="apply_filters">Apply Filters</button></div>
        </form>

        <div class="dv2-table-wrap">
            <table class="dv2-table">
                <thead>
                <tr>
                    <th data-i18n="page_key">Page Key</th>
                    <th data-i18n="route_path">Route</th>
                    <th data-i18n="name_ar">Name AR</th>
                    <th data-i18n="name_en">Name EN</th>
                    <th data-i18n="module_key">Module</th>
                    <th data-i18n="sensitive">Sensitive</th>
                    <th data-i18n="blockable">Blockable</th>
                    <th data-i18n="confidence">Confidence</th>
                    <th data-i18n="reason">Reason</th>
                </tr>
                </thead>
                <tbody>
                <?php if ($rows === []): ?>
                    <tr>
                        <td colspan="9">
                            <div class="empty-state">
                                <div class="icon">🗂️</div>
                                <p data-i18n="empty_placeholder">No records yet</p>
                            </div>
                        </td>
                    </tr>
                <?php endif; ?>
                <?php foreach ($rows as $row): ?>
                    <?php
                    $sensitive = !empty($row['is_sensitive']);
                    $blockable = !empty($row['blockable_by_license']);
                    ?>
                    <tr>
                        <td><code><?= nitg_policy_v2_h((string)($row['page_key'] ?? '')) ?></code></td>
                        <td><code><?= nitg_policy_v2_h((string)($row['route_path'] ?? '')) ?></code></td>
                        <td><?= nitg_policy_v2_h((string)($row['name_ar'] ?? '')) ?></td>
                        <td><?= nitg_policy_v2_h((string)($row['name_en'] ?? '')) ?></td>
                        <td><span class="badge badge-neutral"><?= nitg_policy_v2_h((string)($row['module_key'] ?? '')) ?></span></td>
                        <td><span class="badge <?= $sensitive ? 'badge-warning' : 'badge-muted' ?>"><?= $sensitive ? 'Yes' : 'No' ?></span></td>
                        <td><span class="badge <?= $blockable ? 'badge-success' : 'badge-muted' ?>"><?= $blockable ? 'Yes' : 'No' ?></span></td>
                        <td><?= nitg_policy_v2_h((string)number_format((float)($row['confidence'] ?? 0), 2)) ?></td>
                        <td><?= nitg_policy_v2_h((string)($row['reason_for_blockable'] ?? '')) ?></td>
                    </tr>
                <?php endforeach; ?>
                </tbody>
            </table>
        </div>
    </section>
    <?php

    return (string)ob_get_clean();
}

function nitg_v2_render_license_control_center(array $data, string $csrfToken): string
{
    $license = (array)($data['license'] ?? []);
    $policy = (array)($data['policy'] ?? []);
    $modules = is_array($data['modules_catalog'] ?? null) ? $data['modules_catalog'] : [];
    $pages = is_array($data['pages_catalog'] ?? null) ? $data['pages_catalog'] : [];

    $globalStatus = (string)($policy['global_status'] ?? 'active');
    $globalAr = (string)($policy['developer_message_ar'] ?? '');
    $globalEn = (string)($policy['developer_message_en'] ?? '');

    $maxStudents = (int)($license['max_students'] ?? 0);
    $maxUsers = (int)($license['max_users'] ?? 0);
    $maxBranches = (int)($license['max_branches'] ?? 0);

    $statusOptions = [
        'active' => 'active',
        'maintenance' => 'maintenance',
        'suspended' => 'suspended',
        'revoked' => 'revoked',
        'locked_by_developer' => 'locked_by_developer',
    ];

    $licenseId = (string)($license['license_id'] ?? '');

    ob_start();
    ?>
    <section class="dv2-panel">
        <header class="dv2-panel-head dv2-head-wrap">
            <div>
                <h2 data-i18n="license_control_center">License Control Center</h2>
                <p>
                    <strong><span data-i18n="license_id">License ID</span>:</strong>
                    <code><?= nitg_policy_v2_h($licenseId) ?></code>
                </p>
                <p><strong><?= nitg_policy_v2_h((string)($license['customer_name'] ?? '')) ?></strong> / <?= nitg_policy_v2_h((string)($license['school_name'] ?? '')) ?></p>
            </div>
            <div class="dv2-inline-actions">
                <a class="dv2-btn dv2-btn-ghost" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>" data-i18n="license_details">License Details</a>
                <a class="dv2-btn dv2-btn-ghost" href="/dashboard/licenses" data-i18n="licenses">Licenses</a>
            </div>
        </header>

        <nav class="dv2-tabs">
            <a class="dv2-tab" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>?tab=overview" data-i18n="overview">Overview</a>
            <a class="dv2-tab" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>?tab=live_status" data-i18n="live_status">Live Status</a>
            <a class="dv2-tab active" href="#remote-control" data-i18n="remote_control">Remote Control</a>
            <a class="dv2-tab" href="#pages-control" data-i18n="real_pages_control">Real Pages Control</a>
            <a class="dv2-tab" href="#modules-control" data-i18n="real_modules_control">Real Modules Control</a>
            <a class="dv2-tab" href="#limits-control" data-i18n="limits">Limits</a>
            <a class="dv2-tab" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>?tab=heartbeats" data-i18n="heartbeats">Heartbeats</a>
            <a class="dv2-tab" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>?tab=events" data-i18n="events">Events</a>
            <a class="dv2-tab" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>?tab=raw_payload" data-i18n="raw_payload">Raw Payload</a>
        </nav>

        <form class="js-async-form" method="post" action="/dashboard/api/action" data-confirm-key="confirm_policy_update">
            <input type="hidden" name="csrf_token" value="<?= nitg_policy_v2_h($csrfToken) ?>">
            <input type="hidden" name="action" value="save_license_control">
            <input type="hidden" name="license_id" value="<?= nitg_policy_v2_h($licenseId) ?>">

            <article id="remote-control" class="dv2-subpanel">
                <h3 data-i18n="remote_control">Remote Control</h3>
                <div class="dv2-form-grid">
                    <div>
                        <label data-i18n="global_system_status">Global System Status</label>
                        <select name="global_status">
                            <?php foreach ($statusOptions as $value => $labelKey): ?>
                                <option value="<?= nitg_policy_v2_h($value) ?>" <?= $globalStatus === $value ? 'selected' : '' ?> data-i18n="<?= nitg_policy_v2_h($labelKey) ?>"><?= nitg_policy_v2_h($value) ?></option>
                            <?php endforeach; ?>
                        </select>
                    </div>
                    <div class="full"><label data-i18n="developer_message_ar">Developer Message AR</label><textarea name="developer_message_ar"><?= nitg_policy_v2_h($globalAr) ?></textarea></div>
                    <div class="full"><label data-i18n="developer_message_en">Developer Message EN</label><textarea name="developer_message_en"><?= nitg_policy_v2_h($globalEn) ?></textarea></div>
                </div>
            </article>

            <article id="modules-control" class="dv2-subpanel">
                <h3 data-i18n="real_modules_control">Real Modules Control</h3>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead>
                        <tr>
                            <th data-i18n="enabled">Enabled</th>
                            <th data-i18n="module_key">Module Key</th>
                            <th data-i18n="name_ar">Name AR</th>
                            <th data-i18n="name_en">Name EN</th>
                            <th data-i18n="pages_count">Pages</th>
                            <th data-i18n="developer_message_ar">Message AR</th>
                            <th data-i18n="developer_message_en">Message EN</th>
                        </tr>
                        </thead>
                        <tbody>
                        <?php foreach ($modules as $module): ?>
                            <?php
                            $moduleKey = (string)($module['module_key'] ?? '');
                            if ($moduleKey === '') {
                                continue;
                            }
                            $modulePolicy = is_array($policy['modules'][$moduleKey] ?? null) ? $policy['modules'][$moduleKey] : [];
                            $isBlockable = !empty($module['blockable_by_license']);
                            $isEnabled = array_key_exists('enabled', $modulePolicy) ? !empty($modulePolicy['enabled']) : true;
                            if (!$isBlockable) {
                                $isEnabled = true;
                            }
                            ?>
                            <tr>
                                <td>
                                    <input type="hidden" name="modules[<?= nitg_policy_v2_h($moduleKey) ?>][enabled]" value="0">
                                    <input type="checkbox" name="modules[<?= nitg_policy_v2_h($moduleKey) ?>][enabled]" value="1" <?= $isEnabled ? 'checked' : '' ?> <?= !$isBlockable ? 'disabled' : '' ?>>
                                </td>
                                <td><code><?= nitg_policy_v2_h($moduleKey) ?></code></td>
                                <td><?= nitg_policy_v2_h((string)($module['name_ar'] ?? '')) ?></td>
                                <td><?= nitg_policy_v2_h((string)($module['name_en'] ?? '')) ?></td>
                                <td><?= (int)($module['pages_count'] ?? 0) ?></td>
                                <td><input name="modules[<?= nitg_policy_v2_h($moduleKey) ?>][developer_message_ar]" value="<?= nitg_policy_v2_h((string)($modulePolicy['developer_message_ar'] ?? '')) ?>"></td>
                                <td><input name="modules[<?= nitg_policy_v2_h($moduleKey) ?>][developer_message_en]" value="<?= nitg_policy_v2_h((string)($modulePolicy['developer_message_en'] ?? '')) ?>"></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>
            </article>

            <article id="pages-control" class="dv2-subpanel">
                <h3 data-i18n="real_pages_control">Real Pages Control</h3>
                <div class="dv2-table-wrap">
                    <table class="dv2-table">
                        <thead>
                        <tr>
                            <th data-i18n="enabled">Enabled</th>
                            <th data-i18n="page_key">Page Key</th>
                            <th data-i18n="route_path">Route</th>
                            <th data-i18n="module_key">Module</th>
                            <th data-i18n="sensitive">Sensitive</th>
                            <th data-i18n="blockable">Blockable</th>
                            <th data-i18n="developer_message_ar">Message AR</th>
                            <th data-i18n="developer_message_en">Message EN</th>
                        </tr>
                        </thead>
                        <tbody>
                        <?php foreach ($pages as $page): ?>
                            <?php
                            $pageKey = (string)($page['page_key'] ?? '');
                            if ($pageKey === '') {
                                continue;
                            }
                            $pagePolicy = is_array($policy['pages'][$pageKey] ?? null) ? $policy['pages'][$pageKey] : [];
                            $isBlockable = !empty($page['blockable_by_license']);
                            $isEnabled = array_key_exists('enabled', $pagePolicy) ? !empty($pagePolicy['enabled']) : true;
                            if (!$isBlockable) {
                                $isEnabled = true;
                            }
                            $sensitive = !empty($page['is_sensitive']);
                            ?>
                            <tr>
                                <td>
                                    <input type="hidden" name="pages[<?= nitg_policy_v2_h($pageKey) ?>][enabled]" value="0">
                                    <input type="checkbox" name="pages[<?= nitg_policy_v2_h($pageKey) ?>][enabled]" value="1" <?= $isEnabled ? 'checked' : '' ?> <?= !$isBlockable ? 'disabled' : '' ?>>
                                </td>
                                <td><code><?= nitg_policy_v2_h($pageKey) ?></code></td>
                                <td><code><?= nitg_policy_v2_h((string)($page['route_path'] ?? '')) ?></code></td>
                                <td><span class="badge badge-neutral"><?= nitg_policy_v2_h((string)($page['module_key'] ?? '')) ?></span></td>
                                <td><span class="badge <?= $sensitive ? 'badge-warning' : 'badge-muted' ?>"><?= $sensitive ? 'YES' : 'NO' ?></span></td>
                                <td><span class="badge <?= $isBlockable ? 'badge-success' : 'badge-muted' ?>"><?= $isBlockable ? 'YES' : 'NO' ?></span></td>
                                <td><input name="pages[<?= nitg_policy_v2_h($pageKey) ?>][developer_message_ar]" value="<?= nitg_policy_v2_h((string)($pagePolicy['developer_message_ar'] ?? '')) ?>"></td>
                                <td><input name="pages[<?= nitg_policy_v2_h($pageKey) ?>][developer_message_en]" value="<?= nitg_policy_v2_h((string)($pagePolicy['developer_message_en'] ?? '')) ?>"></td>
                            </tr>
                        <?php endforeach; ?>
                        </tbody>
                    </table>
                </div>
            </article>

            <article id="limits-control" class="dv2-subpanel">
                <h3 data-i18n="limits">Limits</h3>
                <p class="dv2-inline-note" data-i18n="limits_payload_notice">Stored in license payload - enforcement pending on VM1.</p>
                <div class="dv2-form-grid">
                    <div>
                        <label data-i18n="max_students">Max Students</label>
                        <input type="number" min="0" step="1" name="max_students" value="<?= $maxStudents ?>">
                    </div>
                    <div>
                        <label data-i18n="max_users">Max Users</label>
                        <input type="number" min="0" step="1" name="max_users" value="<?= $maxUsers ?>">
                    </div>
                    <div>
                        <label data-i18n="max_branches">Max Branches</label>
                        <input type="number" min="0" step="1" name="max_branches" value="<?= $maxBranches ?>">
                    </div>
                    <div class="full">
                        <label data-i18n="notes">Notes</label>
                        <textarea name="limits_notes"></textarea>
                    </div>
                </div>
            </article>

            <footer class="dv2-inline-actions" style="margin-top:10px;">
                <button class="dv2-btn dv2-btn-primary" type="submit" data-i18n="save">Save</button>
                <a class="dv2-btn dv2-btn-ghost" href="/dashboard/licenses/<?= rawurlencode($licenseId) ?>" data-i18n="cancel">Cancel</a>
            </footer>
        </form>
    </section>
    <?php

    return (string)ob_get_clean();
}
