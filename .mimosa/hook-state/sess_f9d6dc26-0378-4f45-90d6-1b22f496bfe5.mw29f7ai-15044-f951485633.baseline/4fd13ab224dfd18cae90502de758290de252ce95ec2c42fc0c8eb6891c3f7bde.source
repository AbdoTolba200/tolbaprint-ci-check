(function () {
  'use strict';

  function q(selector, root) {
    return (root || document).querySelector(selector);
  }

  function qa(selector, root) {
    return Array.from((root || document).querySelectorAll(selector));
  }

  function text(key) {
    if (!window.DV2I18N || typeof window.DV2I18N.t !== 'function') {
      return key;
    }
    return window.DV2I18N.t(key);
  }

  function esc(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function toast(message, type) {
    const container = q('#dv2-toast-container');
    if (!container) return;

    const item = document.createElement('div');
    item.className = 'dv2-toast ' + (type || 'toast-info');
    item.textContent = message;
    container.appendChild(item);

    setTimeout(function () {
      item.style.opacity = '0';
      item.style.transform = 'translateY(-8px)';
      setTimeout(function () {
        item.remove();
      }, 260);
    }, 2800);
  }

  function openModal(id) {
    const el = q('#' + id);
    if (!el) return;
    if (typeof el.showModal === 'function') {
      el.showModal();
    }
  }

  function closeModal(id) {
    const el = q('#' + id);
    if (!el) return;
    if (typeof el.close === 'function') {
      el.close();
    }
  }
  function showToast(message, type) {
    if (window.Swal && typeof window.Swal.fire === 'function') {
      const icon = type === 'toast-success' ? 'success' : (type === 'toast-error' ? 'error' : 'info');
      window.Swal.fire({
        toast: true,
        position: document.dir === 'rtl' ? 'top-start' : 'top-end',
        timer: 2600,
        timerProgressBar: true,
        showConfirmButton: false,
        icon: icon,
        title: message || ''
      });
      return;
    }
    toast(message, type);
  }

  function confirmAction(message) {
    if (window.Swal && typeof window.Swal.fire === 'function') {
      return window.Swal.fire({
        icon: 'question',
        text: message || text('confirm_action'),
        showCancelButton: true,
        confirmButtonText: text('confirm') || 'Confirm',
        cancelButtonText: text('cancel') || 'Cancel',
        reverseButtons: document.dir === 'rtl'
      }).then(function (res) { return !!res.isConfirmed; });
    }
    return Promise.resolve(window.confirm(message || text('confirm_action')));
  }

  function setButtonLoading(btn, isLoading) {
    if (!btn) return;

    if (isLoading) {
      if (!btn.classList.contains('loading')) {
        const label = btn.innerHTML;
        btn.setAttribute('data-original-html', label);
        btn.setAttribute('data-was-disabled', btn.disabled ? '1' : '0');
        btn.classList.add('loading');
        btn.disabled = true;
        btn.innerHTML = '<span class="dv2-btn-spinner" aria-hidden="true"></span><span class="dv2-btn-text">' + esc(text('loading') || 'Loading...') + '</span>';
      }
      return;
    }

    const original = btn.getAttribute('data-original-html');
    if (original) {
      btn.innerHTML = original;
      btn.removeAttribute('data-original-html');
    }
    const wasDisabled = btn.getAttribute('data-was-disabled') === '1';
    btn.disabled = wasDisabled;
    btn.removeAttribute('data-was-disabled');
    btn.classList.remove('loading');
  }

  function apiRequest(url, options, loadingBtn) {
    var opts = options || {};
    var headers = Object.assign({}, opts.headers || {});
    var metaToken = q('meta[name="csrf-token"]');
    if (metaToken && metaToken.content && !headers['X-CSRF-Token']) {
      headers['X-CSRF-Token'] = metaToken.content;
    }
    opts.headers = headers;
    if (loadingBtn) {
      setButtonLoading(loadingBtn, true);
    }
    return fetch(url, opts).then(function (res) {
      return parseJsonResponse(res);
    }).then(function (data) {
      if (data && data.csrf_token) {
        updateCsrfTokenEverywhere(data.csrf_token);
      } else if (data && data.data && data.data.csrf_token) {
        updateCsrfTokenEverywhere(data.data.csrf_token);
      }
      return data;
    }).finally(function () {
      if (loadingBtn) {
        setButtonLoading(loadingBtn, false);
      }
    });
  }


  function modalByForm(form) {
    const dialog = form.closest('dialog');
    if (!dialog) return null;
    return dialog.id || null;
  }

  function setInputValue(id, value) {
    const el = q('#' + id);
    if (!el) return;
    el.value = value || '';
  }

  function statusBadgeClass(status) {
    const s = String(status || '').toLowerCase().trim();
    if (s === 'active' || s === 'approved' || s === 'online' || s === 'accepted') return 'badge badge-success';
    if (s === 'pending' || s === 'recent') return 'badge badge-warning';
    if (s === 'revoked' || s === 'rejected' || s === 'offline' || s === 'invalid_license' || s === 'clone_blocked') return 'badge badge-danger';
    if (s === 'suspended' || s === 'expired') return 'badge badge-muted';
    return 'badge badge-neutral';
  }

  function statusI18nKey(status) {
    const s = String(status || '').toLowerCase().trim();
    if (s === 'recent') return 'recently_seen';
    return s || 'status';
  }

  function parseJsonResponse(res) {
    return res.text().then(function (bodyText) {
      const raw = bodyText || '';
      let parsed = null;

      try {
        parsed = raw ? JSON.parse(raw) : {};
      } catch (e) {
        parsed = null;
      }

      if (!res.ok) {
        var parsedMessage = (parsed && parsed.message) ? String(parsed.message) : '';

        var parsedCode = parsed && parsed.error_code ? String(parsed.error_code).toLowerCase() : '';

        if (parsed && parsed.csrf_token) {
          updateCsrfTokenEverywhere(parsed.csrf_token);
        }

        if (res.status === 401 || res.status === 403 || parsedCode === 'session_expired') {
          var e1 = new Error(parsedMessage || text('session_expired'));
          e1.code = 'session_expired';
          throw e1;
        }

        if (res.status === 419 || parsedCode === 'invalid_csrf') {
          var e2 = new Error(parsedMessage || text('security_token_expired'));
          e2.code = 'invalid_csrf';
          throw e2;
        }

        if (raw.toLowerCase().indexOf('<html') !== -1 || raw.toLowerCase().indexOf('<!doctype') !== -1) {
          var isLoginPage = raw.toLowerCase().indexOf('developer login') !== -1 || raw.toLowerCase().indexOf('/login') !== -1;
          var e3 = new Error(isLoginPage ? text('session_expired') : text('operation_failed'));
          e3.code = isLoginPage ? 'session_expired' : 'html_response';
          throw e3;
        }

        if (parsedMessage) {
          throw new Error(parsedMessage);
        }

        throw new Error('HTTP ' + res.status + ' ' + res.statusText);
      }

      if (!parsed || typeof parsed !== 'object') {
        throw new Error(text('invalid_json_response'));
      }

      return parsed;
    });
  }

  function applyLicenseSummary(summary) {
    if (!summary || !summary.license_id) return;

    const licenseId = String(summary.license_id);
    const row = q('[data-license-row="' + licenseId + '"]');
    if (!row) return;

    const statusEl = q('[data-cell="status"]', row);
    if (statusEl) {
      const status = String(summary.effective_status || 'active');
      statusEl.className = statusBadgeClass(status);
      statusEl.setAttribute('data-i18n', statusI18nKey(status));
      statusEl.textContent = text(statusI18nKey(status));
    }

    const validityEl = q('[data-cell="validity"]', row);
    if (validityEl) {
      validityEl.innerHTML = esc(summary.valid_from || '-') + '<br>' + esc(summary.expires_at || '-');
    }

    const remainingEl = q('[data-cell="remaining"]', row);
    if (remainingEl) {
      remainingEl.textContent = summary.remaining_days == null ? '-' : String(summary.remaining_days);
    }

    const limitsEl = q('[data-cell="limits"]', row);
    if (limitsEl) {
      limitsEl.textContent = 'students=' + (summary.max_students || 0) + ' users=' + (summary.max_users || 0) + ' branches=' + (summary.max_branches || 0);
    }

    const modulesWrap = q('[data-cell="modules"]', row);
    if (modulesWrap && summary.modules_map && typeof summary.modules_map === 'object') {
      let html = '';
      Object.keys(summary.modules_map).forEach(function (moduleCode) {
        if (summary.modules_map[moduleCode]) {
          html += '<span class="badge badge-neutral">' + esc(moduleCode) + '</span>';
        }
      });
      modulesWrap.innerHTML = html || '-';
    }

    const onlineEl = q('[data-cell="online"]', row);
    if (onlineEl) {
      const onlineStatus = String(summary.online_status || 'offline');
      onlineEl.className = statusBadgeClass(onlineStatus);
      onlineEl.setAttribute('data-i18n', statusI18nKey(onlineStatus));
      onlineEl.textContent = text(statusI18nKey(onlineStatus));
    }

    const lastSeenEl = q('[data-cell="last_seen"]', row);
    if (lastSeenEl) {
      lastSeenEl.textContent = summary.last_seen_at || '-';
    }

    const policyCell = q('[data-cell="policy"]', row);
    if (policyCell) {
      const policy = summary.policy || {};
      if (policy.system_disabled) {
        policyCell.innerHTML = '<span class="badge badge-danger">' + esc(text('system_disabled')) + '</span>';
      } else if (Array.isArray(policy.disabled_pages) && policy.disabled_pages.length > 0) {
        policyCell.innerHTML = '<span class="badge badge-warning">' + esc(text('pages_partially_disabled')) + '</span>';
      } else {
        policyCell.innerHTML = '<span class="badge badge-success">' + esc(text('policy_ok')) + '</span>';
      }
    }
  }

  function setupLanguage() {
    const defaultLang = document.body.getAttribute('data-default-lang') || 'en';
    if (window.DV2I18N && typeof window.DV2I18N.boot === 'function') {
      window.DV2I18N.boot(defaultLang);
    }

    qa('.js-set-lang').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const lang = btn.getAttribute('data-lang') || 'en';
        window.DV2I18N.setLang(lang);
      });
    });
  }

  function setupRefreshButton() {
    qa('.js-refresh-page').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.location.reload();
      });
    });
  }

  function setupCopyButtons() {
    qa('.js-copy').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const value = btn.getAttribute('data-copy') || '';
        if (!value) return;
        navigator.clipboard.writeText(value).then(function () {
          showToast(text('copied'), 'toast-success');
        }).catch(function () {
          showToast(text('copy_failed'), 'toast-error');
        });
      });
    });
  }

  function setupGenericModalButtons() {
    qa('.js-open-modal').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const target = btn.getAttribute('data-target');
        if (!target) return;

        if (target === 'pendingDetailsModal') {
          const details = btn.getAttribute('data-details') || '{}';
          const area = q('#pendingDetailsContent');
          if (area) {
            area.value = details;
          }
        }

        openModal(target);
      });
    });

    qa('.js-close-modal').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const target = btn.getAttribute('data-target');
        if (!target) return;
        closeModal(target);
      });
    });
  }

  function setupPendingModals() {
    qa('.js-open-approve').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const requestId = btn.getAttribute('data-request-id') || '';
        setInputValue('approve_request_id', requestId);
        apiRequest('/dashboard/api/ping', {
          method: 'GET',
          credentials: 'same-origin',
          headers: {
            'X-Requested-With': 'XMLHttpRequest'
          }
        }).catch(function () {
          // The submit handler will surface a precise message if the session is gone.
        });
        openModal('approveModal');
      });
    });

    qa('.js-open-reject').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const requestId = btn.getAttribute('data-request-id') || '';
        setInputValue('reject_request_id', requestId);
        openModal('rejectModal');
      });
    });

    const customerPick = q('#approve_customer_pick');
    if (customerPick) {
      customerPick.addEventListener('change', function () {
        const value = customerPick.value || '';
        const parts = value.split('|');
        if (parts.length >= 2) {
          setInputValue('approve_customer_name', parts[0]);
          setInputValue('approve_school_name', parts[1]);
        }
      });
    }
  }

  function setupLicenseActionModals() {
    qa('.js-open-action-modal').forEach(function (btn) {
      btn.addEventListener('click', function () {
        const target = btn.getAttribute('data-target');
        const licenseId = btn.getAttribute('data-license-id') || '';
        if (!target) return;

        if (target === 'renewModal') {
          setInputValue('renew_license_id', licenseId);
        }

        if (target === 'modulesModal') {
          setInputValue('modules_license_id', licenseId);
          const modulesRaw = btn.getAttribute('data-modules') || '{}';
          let modules = {};
          try {
            modules = JSON.parse(modulesRaw);
          } catch (e) {
            modules = {};
          }
          qa('.js-module-checkbox', q('#modulesModal')).forEach(function (check) {
            const code = check.getAttribute('data-module') || '';
            check.checked = !!modules[code];
          });
        }

        if (target === 'limitsModal') {
          setInputValue('limits_license_id', licenseId);
          setInputValue('limits_max_students', btn.getAttribute('data-max-students') || '0');
          setInputValue('limits_max_users', btn.getAttribute('data-max-users') || '0');
          setInputValue('limits_max_branches', btn.getAttribute('data-max-branches') || '0');
        }

        if (target === 'policyModal') {
          setInputValue('policy_license_id', licenseId);
          const policyRaw = btn.getAttribute('data-policy') || '{}';
          let policy = {};
          try {
            policy = JSON.parse(policyRaw);
          } catch (e) {
            policy = {};
          }

          const systemDisabled = !!policy.system_disabled;
          const systemDisabledEl = q('#policy_system_disabled');
          if (systemDisabledEl) {
            systemDisabledEl.checked = systemDisabled;
          }
          setInputValue('policy_system_disabled_reason', policy.system_disabled_reason || '');

          const disabledPages = Array.isArray(policy.disabled_pages) ? policy.disabled_pages : [];
          qa('.js-policy-page', q('#policyModal')).forEach(function (check) {
            check.checked = disabledPages.indexOf(check.value) !== -1;
          });
        }

        if (target === 'suspendModal') {
          setInputValue('suspend_license_id', licenseId);
        }

        if (target === 'revokeModal') {
          setInputValue('revoke_license_id', licenseId);
        }

        if (target === 'reissueModal') {
          setInputValue('reissue_license_id', licenseId);
        }

        openModal(target);
      });
    });
  }

  function setupCustomerEditModal() {
    qa('.js-open-customer-edit').forEach(function (btn) {
      btn.addEventListener('click', function () {
        setInputValue('customer_id', btn.getAttribute('data-customer-id') || '');
        setInputValue('customer_name', btn.getAttribute('data-customer-name') || '');
        setInputValue('school_name', btn.getAttribute('data-school-name') || '');
        setInputValue('customer_phone', btn.getAttribute('data-phone') || '');
        setInputValue('customer_email', btn.getAttribute('data-email') || '');
        setInputValue('customer_notes', btn.getAttribute('data-notes') || '');
        setInputValue('customer_active', btn.getAttribute('data-is-active') || '1');
        openModal('customerEditModal');
      });
    });

    qa('.js-open-customer-policy').forEach(function (btn) {
      btn.addEventListener('click', function () {
        setInputValue('customer_policy_customer_id', btn.getAttribute('data-customer-id') || '');
        setInputValue('customer_policy_reason', '');

        const title = (btn.getAttribute('data-customer-name') || '') + ' / ' + (btn.getAttribute('data-school-name') || '');
        const titleEl = q('#customer_policy_title');
        if (titleEl) {
          titleEl.textContent = title;
        }

        const sysDisable = q('#customer_policy_system_disabled');
        if (sysDisable) {
          sysDisable.checked = false;
        }

        qa('.js-customer-policy-page', q('#customerPolicyModal')).forEach(function (check) {
          check.checked = false;
        });

        openModal('customerPolicyModal');
      });
    });
  }

  function serializeForm(form) {
    return new FormData(form);
  }

  function setupAsyncForms() {
    qa('.js-async-form').forEach(function (form) {
      form.addEventListener('submit', async function (event) {
        event.preventDefault();

        const confirmKey = form.getAttribute('data-confirm-key');
        if (confirmKey) {
          const ok = await confirmAction(text(confirmKey) || text('confirm_action'));
          if (!ok) return;
        }

        const actionInput = q('input[name="action"]', form);
        const actionName = actionInput ? String(actionInput.value || '') : '';
        if (actionName === 'update_license_policy' || actionName === 'apply_customer_policy') {
          const systemDisabledEl = q('input[name="system_disabled"]', form);
          const reasonEl = q('textarea[name="system_disabled_reason"]', form);
          if (systemDisabledEl && systemDisabledEl.checked) {
            const reason = reasonEl ? String(reasonEl.value || '').trim() : '';
            if (!reason) {
              showToast(text('disable_reason_required'), 'toast-error');
              return;
            }
          }
        }

        const submitBtn = q('button[type="submit"]', form);

        apiRequest(form.action, {
          method: 'POST',
          body: serializeForm(form),
          credentials: 'same-origin',
          headers: {
            'X-Requested-With': 'XMLHttpRequest'
          }
        }, submitBtn).then(function (data) {
          if (!data || (!data.ok && !data.success)) {
            throw new Error((data && data.message) ? data.message : text('operation_failed'));
          }

          showToast(data.message || text('operation_success'), 'toast-success');

          const mode = form.getAttribute('data-success-mode') || '';
          if (mode === 'remove-pending-row') {
            const requestId = data.request_id || (q('input[name="request_id"]', form) ? q('input[name="request_id"]', form).value : '');
            if (requestId) {
              const row = q('[data-pending-row="' + requestId + '"]');
              if (row) {
                row.remove();
              }
            }
          }

          if (data.license) {
            applyLicenseSummary(data.license);
          }

          const modalId = modalByForm(form);
          if (modalId) {
            closeModal(modalId);
          }
        }).catch(function (err) {
          if (err && err.code === 'invalid_csrf') {
            showToast(err.message || text('security_token_expired'), 'toast-error');
            setTimeout(function () { window.location.reload(); }, 900);
            return;
          }
          if (err && err.code === 'session_expired') {
            showToast(err.message || text('session_expired'), 'toast-error');
            setTimeout(function () { window.location.href = '/login'; }, 900);
            return;
          }
          showToast((err && err.message) ? err.message : text('operation_failed'), 'toast-error');
        });
      });
    });
  }

  function buildLiveRow(row) {
    const licenseId = row.public_license_id || '-';
    const activationId = row.activation_public_id || row.activation_id || '-';
    const school = row.school_name || '-';
    const customer = row.customer_name || '-';
    const onlineStatus = row.online_status || 'offline';
    const effectiveStatus = String(row.effective_license_status || 'active').toLowerCase();
    const cloneBlocked = String(row.status || '').toLowerCase() === 'clone_blocked' || !!row.clone_blocked;

    let dotClass = 'status-dot offline';
    if (cloneBlocked || effectiveStatus === 'revoked' || effectiveStatus === 'suspended') {
      dotClass = 'status-dot danger';
    } else if (onlineStatus === 'online') {
      dotClass = 'status-dot online';
    } else if (onlineStatus === 'recent') {
      dotClass = 'status-dot recent';
    }

    let cloneBadge = '-';
    if (cloneBlocked) {
      cloneBadge = '<span class="badge badge-danger">' + esc(text('clone_blocked')) + '</span>';
    } else if (row.clone_warning) {
      cloneBadge = '<span class="badge badge-warning">' + esc(text('possible_clone_detected')) + '</span>';
    }

    const actionCell = licenseId !== '-'
      ? '<a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/licenses/' + encodeURIComponent(licenseId) + '">' + esc(text('view_license')) + '</a> '
        + '<a class="dv2-btn dv2-btn-ghost dv2-btn-xs" href="/dashboard/heartbeats?license_id=' + encodeURIComponent(licenseId) + '">' + esc(text('view_heartbeats')) + '</a>'
      : '-';

    return '<tr>'
      + '<td><code>' + esc(licenseId) + '</code></td>'
      + '<td><code>' + esc(activationId) + '</code></td>'
      + '<td><div class="dv2-live-school"><span class="' + esc(dotClass) + '"></span><strong>' + esc(school) + '</strong> - <span>' + esc(text(statusI18nKey(onlineStatus))) + '</span></div><small>' + esc(customer) + '</small><br><span class="' + esc(statusBadgeClass(onlineStatus)) + '">' + esc(text(statusI18nKey(onlineStatus))) + '</span>' + (cloneBlocked ? ' <span class="badge badge-danger">' + esc(text('clone_blocked')) + '</span>' : '') + '</td>'
      + '<td>' + esc(row.hostname || '-') + '</td>'
      + '<td>' + esc(row.machine_type || '-') + '</td>'
      + '<td>' + esc(row.request_ip || '-') + '</td>'
      + '<td>' + esc(row.last_seen_at || '-') + '</td>'
      + '<td><span class="' + esc(dotClass) + '" aria-hidden="true"></span></td>'
      + '<td>' + esc(row.app_version || '-') + '</td>'
      + '<td><code>' + esc(row.hardware_fingerprint_short || '-') + '</code></td>'
      + '<td>' + cloneBadge + '</td>'
      + '<td>' + actionCell + '</td>'
      + '</tr>';
  }

  function setupLivePolling() {
    const page = document.body.getAttribute('data-page') || '';
    if (page !== '/dashboard/live') {
      return;
    }

    const seconds = parseInt(document.body.getAttribute('data-auto-refresh') || '10', 10);
    if (!seconds || seconds <= 0) {
      return;
    }

    const body = q('#liveTableBody');
    if (!body) {
      return;
    }

    let loading = false;
    function renderLiveLoadingRow() {
      if (q('tr.dv2-loading-row', body)) return;
      body.innerHTML = '<tr class="dv2-loading-row"><td colspan="12"><div class="empty-state"><div class="icon">...</div><p>' + esc(text('table_loading')) + '</p></div></td></tr>';
    }

    function refreshLive() {
      if (loading) return;
      loading = true;
      body.classList.add('is-polling');
      if (!body.children.length) {
        renderLiveLoadingRow();
      }
      const search = q('input[name="search"]') ? q('input[name="search"]').value : '';
      const onlineFilter = q('select[name="online_filter"]') ? q('select[name="online_filter"]').value : 'all';
      const url = '/dashboard/api/live?search=' + encodeURIComponent(search) + '&online_filter=' + encodeURIComponent(onlineFilter);

      apiRequest(url, {
        credentials: 'same-origin',
        headers: {
          'X-Requested-With': 'XMLHttpRequest'
        }
      }).then(function (data) {
        if (!data || (!data.ok && !data.success) || !Array.isArray(data.rows)) return;
        if (data.rows.length === 0) {
          body.innerHTML = '<tr><td colspan="12"><div class="empty-state"><div class="icon">📭</div><p>' + esc(text('no_live_appliances')) + '</p></div></td></tr>';
          return;
        }

        body.innerHTML = data.rows.map(buildLiveRow).join('');
      }).catch(function () {
        // Silent for periodic polling.
      }).finally(function () {
        loading = false;
        body.classList.remove('is-polling');
      });
    }

    refreshLive();
    setInterval(function () {
      const anyOpenDialog = qa('dialog').some(function (dlg) { return dlg.open; });
      if (anyOpenDialog) return;
      refreshLive();
    }, seconds * 1000);
  }


  function updateCsrfTokenEverywhere(token) {
    if (!token) return;
    var meta = q('meta[name="csrf-token"]');
    if (meta) meta.content = token;
    qa('input[name="csrf_token"]').forEach(function (el) {
      el.value = token;
    });
  }

  function setupSessionKeepalive() {
    var intervalMs = 4 * 60 * 1000;
    setInterval(function () {
      apiRequest('/dashboard/api/ping', {
        method: 'GET',
        credentials: 'same-origin',
        headers: {
          'X-Requested-With': 'XMLHttpRequest'
        }
      }).then(function (data) {
        if (data && data.data && data.data.csrf_token) {
          updateCsrfTokenEverywhere(data.data.csrf_token);
        }
      }).catch(function (err) {
        if (err && err.code === 'session_expired') {
          showToast(text('session_keepalive_failed'), 'toast-error');
        }
      });
    }, intervalMs);
  }

  function setupInitialToast() {
    const marker = q('.js-initial-toast');
    if (!marker) return;
    const msg = marker.getAttribute('data-toast-message') || '';
    const type = marker.getAttribute('data-toast-type') || 'toast-info';
    if (msg) {
      showToast(msg, type);
    }
    marker.remove();
  }

  window.setButtonLoading = setButtonLoading;

  document.addEventListener('DOMContentLoaded', function () {
    setupLanguage();
    setupRefreshButton();
    setupCopyButtons();
    setupGenericModalButtons();
    setupPendingModals();
    setupLicenseActionModals();
    setupCustomerEditModal();
    setupAsyncForms();
    setupLivePolling();
    setupSessionKeepalive();
    setupInitialToast();
  });
})();
