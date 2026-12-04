/**
 * Reports dashboard — professional accounting reports, Trial Balance, P&L,
 * Balance Sheet, GSTR-1, GSTR-3B, and transaction registers.
 *
 * MONEY IS INTEGER PAISE over the wire. Display formats in Indian numbering (₹ X,XX,XXX.XX).
 */

var Reports = (function () {
  var token = '';
  var apiBase = CONFIG.API_BASE;

  var $ = function (id) { return document.getElementById(id); };

  /** Format integer paise into Indian currency format (e.g. ₹ 1,23,456.78). */
  function formatRupees(paise) {
    if (paise == null || isNaN(paise)) return '₹0.00';
    var isNeg = paise < 0;
    var abs = Math.abs(Math.round(paise));
    var whole = Math.floor(abs / 100).toString();
    var dec = (abs % 100).toString().padStart(2, '0');
    var grouped = '';
    if (whole.length <= 3) {
      grouped = whole;
    } else {
      var head = whole.length - 3;
      var lastThree = whole.substring(head);
      var rest = whole.substring(0, head);
      var restGrouped = rest.replace(/\B(?=(\d{2})+(?!\d))/g, ',');
      grouped = restGrouped + ',' + lastThree;
    }
    return (isNeg ? '-' : '') + '₹' + grouped + '.' + dec;
  }

  /** Format decimal rupees (from GSTR outputs) into Indian currency format. */
  function formatRupeesNumber(rupees) {
    if (rupees == null || isNaN(rupees)) return '₹0.00';
    var isNeg = rupees < 0;
    var abs = Math.abs(Number(rupees));
    var fixed = abs.toFixed(2);
    var parts = fixed.split('.');
    var whole = parts[0];
    var dec = parts[1] || '00';
    var grouped = '';
    if (whole.length <= 3) {
      grouped = whole;
    } else {
      var head = whole.length - 3;
      var lastThree = whole.substring(head);
      var rest = whole.substring(0, head);
      var restGrouped = rest.replace(/\B(?=(\d{2})+(?!\d))/g, ',');
      grouped = restGrouped + ',' + lastThree;
    }
    return (isNeg ? '-' : '') + '₹' + grouped + '.' + dec;
  }

  var money = formatRupees;

  function api(path, opts) {
    opts = opts || {};
    return fetch(apiBase + path, Object.assign({}, opts, {
      headers: Object.assign({
        Authorization: 'Bearer ' + token,
        'Content-Type': 'application/json',
      }, opts.headers || {}),
    }));
  }

  async function errorText(res) {
    try { var body = await res.json(); return body.error || ('HTTP ' + res.status); }
    catch (e) { return 'HTTP ' + res.status; }
  }

  function say(id, text, kind) {
    var el = $(id);
    if (!el) return;
    el.textContent = text;
    el.className = 'msg ' + (kind || '');
  }

  // Gate unlock
  async function unlock() {
    token = $('token').value.trim();
    if (!token) return say('gate-msg', 'Paste the admin token first.', 'bad');

    say('gate-msg', 'Checking…');
    try {
      var res = await api('/reports/profit-loss');
      if (res.status === 401) return say('gate-msg', 'That token was rejected.', 'bad');
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');

      $('gate').hidden = true;
      $('app').hidden = false;
      loadReports();
    } catch (err) {
      say('gate-msg', 'Could not reach the API: ' + err.message, 'bad');
    }
  }

  // Period controls
  var fromInput = $('from');
  var toInput = $('to');

  function loadDates() {
    var now = new Date();
    var month = now.getMonth(); // 0-11
    var year = now.getFullYear();
    var fyStart = month >= 3 ? year : year - 1;

    fromInput.value = fyStart + '-04-01';
    toInput.value = year + '-' + String(month + 1).padStart(2, '0') + '-' + String(now.getDate()).padStart(2, '0');
  }
  loadDates();

  function periodParams() {
    return '?' + (fromInput.value ? 'from=' + fromInput.value : '') +
                 (toInput.value ? '&to=' + toInput.value : '');
  }

  /** Convert from date (YYYY-MM-DD) into GST filing period MMYYYY (e.g. 112026). */
  function getGstrPeriod() {
    if (fromInput.value && /^\d{4}-\d{2}/.test(fromInput.value)) {
      var parts = fromInput.value.split('-');
      return parts[1] + parts[0];
    }
    var now = new Date();
    return String(now.getMonth() + 1).padStart(2, '0') + String(now.getFullYear());
  }

  // Tabs
  $('tabs').addEventListener('click', function (e) {
    var tab = e.target.closest('.tab');
    if (!tab) return;
    document.querySelectorAll('.tab').forEach(function (t) { t.classList.remove('active'); });
    tab.classList.add('active');
    document.querySelectorAll('.section').forEach(function (s) { s.classList.remove('active'); });
    var targetSec = $('section-' + tab.dataset.tab);
    if (targetSec) targetSec.classList.add('active');

    loadActiveTab(tab.dataset.tab);
  });

  function loadActiveTab(tabName) {
    if (tabName === 'trial') loadTrialBalance();
    else if (tabName === 'pnl') loadProfitLoss();
    else if (tabName === 'balance') loadBalanceSheet();
    else if (tabName === 'gstr1') loadGSTR1();
    else if (tabName === 'gstr3b') loadGSTR3B();
    else if (tabName === 'sales') loadSalesRegister();
    else if (tabName === 'purchase') loadPurchaseRegister();
    else if (tabName === 'cash') loadCashBook();
    else if (tabName === 'stock') loadStockReport();
  }

  $('refresh').addEventListener('click', function () {
    var activeTab = document.querySelector('.tab.active');
    if (activeTab) loadActiveTab(activeTab.dataset.tab);
  });

  function preparePrint() {
    var activeTab = document.querySelector('.tab.active');
    var activeSection = document.querySelector('.section.active');
    var heading = activeSection && activeSection.querySelector('h2');
    var title = heading ? heading.textContent.trim() : 'Business report';
    document.body.dataset.reportTitle = title;
    var period = activeTab && activeTab.dataset.tab === 'stock'
      ? 'All available stock'
      : ((fromInput.value || 'Start') + ' to ' + (toInput.value || 'Today'));
    var generated = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date());
    var meta = $('print-meta');
    if (meta) meta.textContent = period + '  ·  Generated ' + generated;
    document.title = title + ' - Hisab';
  }

  $('print-pdf').addEventListener('click', function () {
    preparePrint();
    window.print();
  });
  window.addEventListener('beforeprint', preparePrint);

  $('download').addEventListener('click', function () {
    var activeTab = document.querySelector('.tab.active').dataset.tab;
    if (activeTab === 'trial') downloadReport('trial-balance');
    else if (activeTab === 'pnl') downloadReport('profit-loss');
    else if (activeTab === 'balance') downloadReport('balance-sheet');
    else if (activeTab === 'sales') downloadReport('sales-register');
    else if (activeTab === 'purchase') downloadReport('purchase-register');
    else if (activeTab === 'cash') downloadReport('cash-book');
    else if (activeTab === 'stock') downloadReport('stock');
    else if (activeTab === 'gstr1') downloadGSTR('gstr1');
    else if (activeTab === 'gstr3b') downloadGSTR('gstr3b');
  });

  var gstr1Btn = $('gstr1-download-btn');
  if (gstr1Btn) gstr1Btn.addEventListener('click', function () { downloadGSTR('gstr1'); });
  var gstr3bBtn = $('gstr3b-download-btn');
  if (gstr3bBtn) gstr3bBtn.addEventListener('click', function () { downloadGSTR('gstr3b'); });

  async function loadReports() {
    loadTrialBalance();
  }

  // ==========================================
  // 1. TRIAL BALANCE
  // ==========================================
  async function loadTrialBalance() {
    var url = '/reports/trial-balance' + periodParams();
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api(url);
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderTrialBalance(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  function renderTrialBalance(data) {
    var accounts = data.accounts || [];
    var totalDebit = data.totalDebit || 0;
    var totalCredit = data.totalCredit || 0;
    var net = data.net || 0;
    var isBalanced = data.balanced !== undefined ? data.balanced : (net === 0);

    $('tb-total-debit').textContent = formatRupees(totalDebit);
    $('tb-total-credit').textContent = formatRupees(totalCredit);
    $('tb-net-diff').textContent = formatRupees(Math.abs(net));

    var badge = $('tb-status-badge');
    if (isBalanced) {
      badge.textContent = 'Balanced (Dr = Cr)';
      badge.className = 'badge badge-ok';
    } else {
      badge.textContent = 'Unbalanced (Diff: ' + formatRupees(net) + ')';
      badge.className = 'badge badge-bad';
    }

    var tbody = $('trial-rows');
    if (!accounts.length) {
      tbody.innerHTML = '<tr><td colspan="6" class="note" style="text-align:center; padding:18px;">No ledger transactions in this period.</td></tr>';
      $('trial-foot').innerHTML = '';
      return;
    }

    var rows = accounts.map(function (a) {
      var netBal = (a.debit_paise || 0) - (a.credit_paise || 0);
      var balLabel = netBal >= 0 ? formatRupees(netBal) + ' Dr' : formatRupees(-netBal) + ' Cr';
      return '<tr>' +
        '<td><code>' + (a.code || '') + '</code></td>' +
        '<td>' + displayName(a.name || a.code) + '</td>' +
        '<td><span class="badge badge-neutral" style="font-size:10px;">' + (a.type || 'account') + '</span></td>' +
        '<td class="r">' + (a.debit_paise ? formatRupees(a.debit_paise) : '—') + '</td>' +
        '<td class="r">' + (a.credit_paise ? formatRupees(a.credit_paise) : '—') + '</td>' +
        '<td class="r" style="font-weight:600;">' + balLabel + '</td>' +
      '</tr>';
    });
    tbody.innerHTML = rows.join('');

    var tfoot = $('trial-foot');
    tfoot.innerHTML = '<tr class="total">' +
      '<td colspan="3">Total (' + accounts.length + ' accounts)</td>' +
      '<td class="r">' + formatRupees(totalDebit) + '</td>' +
      '<td class="r">' + formatRupees(totalCredit) + '</td>' +
      '<td class="r">' + (isBalanced ? '₹0.00' : formatRupees(net)) + '</td>' +
    '</tr>';
  }

  // ==========================================
  // 2. PROFIT & LOSS STATEMENT
  // ==========================================
  async function loadProfitLoss() {
    var url = '/reports/profit-loss' + periodParams();
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api(url);
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderPnl(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  function renderPnl(data) {
    var revenue = data.revenue || {};
    var totalRevenue = revenue.total_paise || 0;
    var cogs = data.cost_of_goods_sold_paise || 0;
    var grossProfit = data.gross_profit_paise || (totalRevenue - cogs);
    var netProfit = data.net_profit_paise || 0;

    $('pl-total-revenue').textContent = formatRupees(totalRevenue);
    $('pl-cogs').textContent = formatRupees(cogs);
    $('pl-gross-profit').textContent = formatRupees(grossProfit);
    $('pl-net-profit').textContent = formatRupees(netProfit);

    var badge = $('pnl-status-badge');
    if (netProfit >= 0) {
      badge.textContent = 'Net Profit: ' + formatRupees(netProfit);
      badge.className = 'badge badge-ok';
    } else {
      badge.textContent = 'Net Loss: ' + formatRupees(netProfit);
      badge.className = 'badge badge-bad';
    }

    var alertEl = $('pnl-alert');
    if (data.zero_cost_opening_stock_caveat) {
      alertEl.innerHTML = '<div class="alert-banner alert-warn">' +
        '<strong>Notice:</strong> Some sold items had zero-cost opening stock lots; gross profit may be overstated.' +
      '</div>';
    } else {
      alertEl.innerHTML = '';
    }

    var rows = [];

    // Section I: Revenue
    rows.push('<tr class="subtotal"><td colspan="3" style="font-weight:700;">I. REVENUE FROM OPERATIONS</td></tr>');
    rows.push('<tr><td style="padding-left:18px;">Sale of Goods / Products (4000)</td><td class="r">' + formatRupees(revenue.goods_paise || 0) + '</td><td></td></tr>');
    rows.push('<tr><td style="padding-left:18px;">Sale of Services (4100)</td><td class="r">' + formatRupees(revenue.services_paise || 0) + '</td><td></td></tr>');
    if (revenue.other_paise) {
      rows.push('<tr><td style="padding-left:18px;">Other Operating Revenue</td><td class="r">' + formatRupees(revenue.other_paise) + '</td><td></td></tr>');
    }
    rows.push('<tr class="subtotal"><td style="padding-left:18px; font-weight:600;">Total Revenue (I)</td><td class="r" style="font-weight:600;">' + formatRupees(totalRevenue) + '</td><td></td></tr>');

    // Section II: Cost of Goods Sold
    rows.push('<tr class="subtotal"><td colspan="3" style="font-weight:700;">II. COST OF GOODS SOLD</td></tr>');
    rows.push('<tr><td style="padding-left:18px;">Cost of Materials / Goods Sold (5000)</td><td class="r">' + formatRupees(cogs) + '</td><td></td></tr>');
    rows.push('<tr class="subtotal"><td style="padding-left:18px; font-weight:600;">Total Cost of Sales (II)</td><td class="r" style="font-weight:600;">' + formatRupees(cogs) + '</td><td></td></tr>');

    // Section III: Gross Profit
    var marginPct = totalRevenue > 0 ? ((grossProfit / totalRevenue) * 100).toFixed(1) + '%' : '—';
    rows.push('<tr class="total"><td style="font-weight:700;">III. GROSS PROFIT (I - II) [Margin: ' + marginPct + ']</td><td class="r" style="font-weight:700;">' + formatRupees(grossProfit) + '</td><td></td></tr>');

    // Section IV: Operating Expenses
    rows.push('<tr class="subtotal"><td colspan="3" style="font-weight:700;">IV. OPERATING EXPENSES</td></tr>');
    var expenses = data.expenses || [];
    if (expenses.length) {
      expenses.forEach(function (e) {
        rows.push('<tr><td style="padding-left:18px;">' + displayName(e.name || e.code) + ' <code>' + (e.code || '') + '</code></td><td class="r">' + formatRupees(e.amount_paise) + '</td><td></td></tr>');
      });
    } else {
      rows.push('<tr><td colspan="3" style="padding-left:18px; color:var(--muted);">No other operating expenses recorded in period.</td></tr>');
    }
    var totalExpenses = data.total_other_expenses_paise || (expenses.reduce(function (s, x) { return s + (x.amount_paise || 0); }, 0));
    rows.push('<tr class="subtotal"><td style="padding-left:18px; font-weight:600;">Total Operating Expenses (IV)</td><td class="r" style="font-weight:600;">' + formatRupees(totalExpenses) + '</td><td></td></tr>');

    // Section V: Net Profit / Loss
    rows.push('<tr class="total"><td style="font-weight:700; font-size:14px;">V. NET PROFIT / (LOSS) FOR THE PERIOD (III - IV)</td><td class="r" style="font-weight:700; font-size:14px;' + (netProfit >= 0 ? 'color:var(--credit-text);' : 'color:var(--debit-text);') + '">' + formatRupees(netProfit) + '</td><td></td></tr>');

    $('pl-items').innerHTML = rows.join('');
  }

  // ==========================================
  // 3. BALANCE SHEET
  // ==========================================
  async function loadBalanceSheet() {
    var url = '/reports/balance-sheet?as_of=' + (toInput.value || '');
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api(url);
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderBalanceSheet(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  function renderBalanceSheet(data) {
    var totals = data.totals || {};
    var assetsTotal = totals.assets_paise || 0;
    var liabEquityTotal = totals.liabilities_and_equity_paise || 0;
    var earnings = data.earnings_to_date_paise || 0;
    var assetsData = data.assets || {};
    var liabData = data.liabilities || {};
    var equityData = data.equity || {};
    var isBalanced = data.balanced !== undefined ? data.balanced : (assetsTotal === liabEquityTotal);

    var totalLiabilities = (liabData.sundry_creditors_paise || 0) + (liabData.output_gst_paise || 0) + (liabData.other_liabilities_paise || 0);
    var totalEquity = liabEquityTotal - totalLiabilities;

    $('bs-assets').textContent = formatRupees(assetsTotal);
    $('bs-liabilities').textContent = formatRupees(totalLiabilities);
    $('bs-equity').textContent = formatRupees(totalEquity);
    $('bs-total-liab-equity').textContent = formatRupees(liabEquityTotal);

    var badge = $('bs-status-badge');
    if (isBalanced) {
      badge.textContent = 'Balanced (Assets = Liabilities + Equity)';
      badge.className = 'badge badge-ok';
    } else {
      var diff = Math.abs(assetsTotal - liabEquityTotal);
      badge.textContent = 'Unbalanced (Diff: ' + formatRupees(diff) + ')';
      badge.className = 'badge badge-bad';
    }

    // Assets table
    var at = $('bs-assets-table');
    var ar = [];
    ar.push('<thead><tr><th>Particulars</th><th class="r">Schedule / Account</th><th class="r">Amount (₹)</th></tr></thead><tbody>');
    ar.push('<tr class="subtotal"><td colspan="3" style="font-weight:700;">CURRENT ASSETS</td></tr>');
    ar.push('<tr><td style="padding-left:18px;">Cash in Hand</td><td class="r"><code>1000</code></td><td class="r">' + formatRupees(assetsData.cash_paise || 0) + '</td></tr>');
    ar.push('<tr><td style="padding-left:18px;">Bank Accounts</td><td class="r"><code>1010</code></td><td class="r">' + formatRupees(assetsData.bank_paise || 0) + '</td></tr>');
    ar.push('<tr><td style="padding-left:18px;">Trade Receivables (Sundry Debtors)</td><td class="r"><code>1100</code></td><td class="r">' + formatRupees(assetsData.sundry_debtors_paise || 0) + '</td></tr>');
    ar.push('<tr><td style="padding-left:18px;">Inventories (Stock in Hand)</td><td class="r"><code>1200</code></td><td class="r">' + formatRupees(assetsData.stock_in_hand_paise || 0) + '</td></tr>');
    ar.push('<tr><td style="padding-left:18px;">GST Input Tax Credit</td><td class="r"><code>1300–1320</code></td><td class="r">' + formatRupees(assetsData.input_gst_paise || 0) + '</td></tr>');
    if (assetsData.other_assets_paise) {
      ar.push('<tr><td style="padding-left:18px;">Other Current Assets</td><td class="r">—</td><td class="r">' + formatRupees(assetsData.other_assets_paise) + '</td></tr>');
    }
    ar.push('<tr class="total"><td colspan="2" style="font-weight:700;">TOTAL ASSETS</td><td class="r" style="font-weight:700;">' + formatRupees(assetsTotal) + '</td></tr>');
    ar.push('</tbody>');
    at.innerHTML = ar.join('');

    // Liabilities table
    var lt = $('bs-liabilities-table');
    var lr = [];
    lr.push('<thead><tr><th>Particulars</th><th class="r">Schedule / Account</th><th class="r">Amount (₹)</th></tr></thead><tbody>');

    lr.push('<tr class="subtotal"><td colspan="3" style="font-weight:700;">CURRENT LIABILITIES</td></tr>');
    lr.push('<tr><td style="padding-left:18px;">Trade Payables (Sundry Creditors)</td><td class="r"><code>2000</code></td><td class="r">' + formatRupees(liabData.sundry_creditors_paise || 0) + '</td></tr>');
    lr.push('<tr><td style="padding-left:18px;">GST Output Tax Liability</td><td class="r"><code>2100–2120</code></td><td class="r">' + formatRupees(liabData.output_gst_paise || 0) + '</td></tr>');
    if (liabData.other_liabilities_paise) {
      lr.push('<tr><td style="padding-left:18px;">Other Liabilities</td><td class="r">—</td><td class="r">' + formatRupees(liabData.other_liabilities_paise) + '</td></tr>');
    }
    lr.push('<tr class="subtotal"><td colspan="2" style="padding-left:18px; font-weight:600;">Total Liabilities</td><td class="r" style="font-weight:600;">' + formatRupees(totalLiabilities) + '</td></tr>');

    lr.push('<tr class="subtotal"><td colspan="3" style="font-weight:700;">EQUITY &amp; RESERVES</td></tr>');
    lr.push('<tr><td style="padding-left:18px;">Capital Account</td><td class="r"><code>3000</code></td><td class="r">' + formatRupees(equityData.capital_paise || 0) + '</td></tr>');
    if (equityData.opening_stock_adjustment_paise) {
      lr.push('<tr><td style="padding-left:18px;">Opening Stock Adjustment</td><td class="r"><code>3100</code></td><td class="r">' + formatRupees(equityData.opening_stock_adjustment_paise) + '</td></tr>');
    }
    if (equityData.other_equity_paise) {
      lr.push('<tr><td style="padding-left:18px;">Other Reserves &amp; Surplus</td><td class="r">—</td><td class="r">' + formatRupees(equityData.other_equity_paise) + '</td></tr>');
    }
    lr.push('<tr><td style="padding-left:18px;">Retained Earnings to Date</td><td class="r">—</td><td class="r">' + formatRupees(earnings) + '</td></tr>');
    lr.push('<tr class="subtotal"><td colspan="2" style="padding-left:18px; font-weight:600;">Total Equity</td><td class="r" style="font-weight:600;">' + formatRupees(totalEquity) + '</td></tr>');

    lr.push('<tr class="total"><td colspan="2" style="font-weight:700;">TOTAL LIABILITIES &amp; EQUITY</td><td class="r" style="font-weight:700;">' + formatRupees(liabEquityTotal) + '</td></tr>');
    lr.push('</tbody>');
    lt.innerHTML = lr.join('');
  }

  // ==========================================
  // 4. GSTR-1
  // ==========================================
  async function loadGSTR1() {
    $('refresh').textContent = 'Loading…';
    try {
      var period = getGstrPeriod();
      var res = await api('/reports/gstr1?period=' + period);
      if (!res.ok) {
        var errBody = await res.json().catch(function () { return {}; });
        if (errBody.validation) {
          showGSTR1(errBody, period);
          return say('gate-msg', errBody.error || 'GSTR-1 preflight failed', 'bad');
        }
        return say('gate-msg', errBody.error || ('HTTP ' + res.status), 'bad');
      }
      var data = await res.json();
      showGSTR1(data, period);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  function showGSTR1(data, period) {
    var metaEl = $('gstr1-meta');
    if (metaEl) metaEl.textContent = 'Period: ' + (data.fp || period) + ' | GSTIN: ' + (data.gstin || 'Unconfigured');

    var validation = data.validation || { ok: true, errors: [] };
    var badge = $('gstr1-status-badge');
    var alertEl = $('gstr1-alert');

    if (!validation.ok && validation.errors && validation.errors.length) {
      badge.textContent = 'Preflight Issues (' + validation.errors.length + ')';
      badge.className = 'badge badge-bad';
      var errHtml = '<div class="alert-banner alert-bad"><strong>Preflight Validation Warnings:</strong><ul style="margin:4px 0 0; padding-left:20px;">' +
        validation.errors.map(function (e) {
          return '<li><strong>' + e.field + ':</strong> ' + e.message + ' (Refs: ' + (e.client_refs || []).slice(0, 3).join(', ') + ')</li>';
        }).join('') +
        '</ul></div>';
      alertEl.innerHTML = errHtml;
    } else {
      badge.textContent = 'Validated & Ready';
      badge.className = 'badge badge-ok';
      alertEl.innerHTML = '';
    }

    var payload = data.data || {};
    var b2b = payload.b2b || [];
    var b2cs = payload.b2cs || [];
    var hsn = payload.hsn_b2c || [];
    var cdnr = payload.cdnr || [];
    var docIssue = payload.doc_issue || [];

    // KPI Aggregations
    var totTaxable = 0, totIgst = 0, totCgst = 0, totSgst = 0;

    // 1. B2B Table
    var b2bRows = [];
    b2b.forEach(function (buyer) {
      (buyer.inv || []).forEach(function (inv) {
        (inv.itms || []).forEach(function (itm) {
          var d = itm.itm_det || {};
          totTaxable += d.txval || 0;
          totIgst += d.iamt || 0;
          totCgst += d.camt || 0;
          totSgst += d.samt || 0;
          b2bRows.push('<tr>' +
            '<td><code>' + (buyer.ctin || '') + '</code></td>' +
            '<td>' + (inv.inum || '—') + '</td>' +
            '<td>' + (inv.idt || '—') + '</td>' +
            '<td class="r">' + formatRupeesNumber(inv.val) + '</td>' +
            '<td>' + (inv.pos || '—') + '</td>' +
            '<td class="r">' + (d.rt || 0) + '%</td>' +
            '<td class="r">' + formatRupeesNumber(d.txval) + '</td>' +
            '<td class="r">' + formatRupeesNumber(d.iamt) + '</td>' +
            '<td class="r">' + formatRupeesNumber(d.camt) + '</td>' +
            '<td class="r">' + formatRupeesNumber(d.samt) + '</td>' +
          '</tr>');
        });
      });
    });
    $('gstr1-b2b-rows').innerHTML = b2bRows.length ? b2bRows.join('') : '<tr><td colspan="10" class="note" style="text-align:center; padding:12px;">No B2B registered invoices in this period.</td></tr>';

    // 2. B2CS Table
    var b2csRows = [];
    b2cs.forEach(function (r) {
      totTaxable += r.txval || 0;
      totIgst += r.iamt || 0;
      totCgst += r.camt || 0;
      totSgst += r.samt || 0;
      b2csRows.push('<tr>' +
        '<td><span class="badge badge-neutral">' + (r.sply_ty || 'INTRA') + '</span></td>' +
        '<td>State ' + (r.pos || '—') + '</td>' +
        '<td class="r">' + (r.rt || 0) + '%</td>' +
        '<td class="r">' + formatRupeesNumber(r.txval) + '</td>' +
        '<td class="r">' + formatRupeesNumber(r.iamt) + '</td>' +
        '<td class="r">' + formatRupeesNumber(r.camt) + '</td>' +
        '<td class="r">' + formatRupeesNumber(r.samt) + '</td>' +
        '<td class="r">' + formatRupeesNumber(r.csamt) + '</td>' +
      '</tr>');
    });
    $('gstr1-b2cs-rows').innerHTML = b2csRows.length ? b2csRows.join('') : '<tr><td colspan="8" class="note" style="text-align:center; padding:12px;">No B2CS supplies in this period.</td></tr>';

    // 3. HSN Table
    var hsnRows = [];
    hsn.forEach(function (h) {
      hsnRows.push('<tr>' +
        '<td>' + (h.num || '—') + '</td>' +
        '<td><code>' + (h.hsn_sc || '—') + '</code></td>' +
        '<td>' + displayName(h.desc || '—') + '</td>' +
        '<td>' + (h.uqc || 'NOS') + '</td>' +
        '<td class="r">' + (h.qty != null ? h.qty : '—') + '</td>' +
        '<td class="r">' + (h.rt || 0) + '%</td>' +
        '<td class="r">' + formatRupeesNumber(h.txval) + '</td>' +
        '<td class="r">' + formatRupeesNumber(h.iamt) + '</td>' +
        '<td class="r">' + formatRupeesNumber(h.camt) + '</td>' +
        '<td class="r">' + formatRupeesNumber(h.samt) + '</td>' +
      '</tr>');
    });
    $('gstr1-hsn-rows').innerHTML = hsnRows.length ? hsnRows.join('') : '<tr><td colspan="10" class="note" style="text-align:center; padding:12px;">No HSN summary data available.</td></tr>';

    // 4. CDNR Table
    var cdnrRows = [];
    cdnr.forEach(function (b) {
      (b.nt || []).forEach(function (n) {
        (n.itms || []).forEach(function (itm) {
          var d = itm.itm_det || {};
          totTaxable -= d.txval || 0;
          totIgst -= d.iamt || 0;
          totCgst -= d.camt || 0;
          totSgst -= d.samt || 0;
          cdnrRows.push('<tr>' +
            '<td><code>' + (b.ctin || '') + '</code></td>' +
            '<td>' + (n.nt_num || '—') + '</td>' +
            '<td>' + (n.nt_dt || '—') + '</td>' +
            '<td><span class="badge badge-warn">' + (n.ntty || 'C') + '</span></td>' +
            '<td>' + (n.inum || '—') + '</td>' +
            '<td class="r">' + formatRupeesNumber(n.val) + '</td>' +
            '<td class="r">' + (d.rt || 0) + '%</td>' +
            '<td class="r">' + formatRupeesNumber(d.txval) + '</td>' +
            '<td class="r">' + formatRupeesNumber(d.iamt) + '</td>' +
            '<td class="r">' + formatRupeesNumber(d.camt) + '</td>' +
            '<td class="r">' + formatRupeesNumber(d.samt) + '</td>' +
          '</tr>');
        });
      });
    });
    $('gstr1-cdnr-rows').innerHTML = cdnrRows.length ? cdnrRows.join('') : '<tr><td colspan="11" class="note" style="text-align:center; padding:12px;">No registered credit/debit notes in this period.</td></tr>';

    // 5. Doc Issue Table
    var docRows = [];
    docIssue.forEach(function (g) {
      var nature = g.doc_num === 1 ? 'Invoices for Outward Supply' : (g.doc_num === 5 ? 'Credit Notes' : 'Documents (Type ' + g.doc_num + ')');
      (g.docs || []).forEach(function (doc) {
        docRows.push('<tr>' +
          '<td><strong>' + nature + '</strong></td>' +
          '<td><code>' + (doc.from || '—') + '</code></td>' +
          '<td><code>' + (doc.to || '—') + '</code></td>' +
          '<td class="r">' + (doc.totnum || 0) + '</td>' +
          '<td class="r">' + (doc.cancel || 0) + '</td>' +
          '<td class="r" style="font-weight:600;">' + (doc.net_issue || 0) + '</td>' +
        '</tr>');
      });
    });
    $('gstr1-doc-rows').innerHTML = docRows.length ? docRows.join('') : '<tr><td colspan="6" class="note" style="text-align:center; padding:12px;">No document ranges recorded in this period.</td></tr>';

    // Update KPIs
    $('gstr1-kpi-taxable').textContent = formatRupeesNumber(totTaxable);
    $('gstr1-kpi-igst').textContent = formatRupeesNumber(totIgst);
    $('gstr1-kpi-cgst').textContent = formatRupeesNumber(totCgst);
    $('gstr1-kpi-sgst').textContent = formatRupeesNumber(totSgst);
    say('gate-msg', 'GSTR-1 for ' + period + ' loaded successfully', 'ok');
  }

  // ==========================================
  // 5. GSTR-3B
  // ==========================================
  async function loadGSTR3B() {
    $('refresh').textContent = 'Loading…';
    try {
      var period = getGstrPeriod();
      var res = await api('/reports/gstr3b?period=' + period);
      if (!res.ok) {
        var errBody = await res.json().catch(function () { return {}; });
        if (errBody.validation) {
          showGSTR3B(errBody, period);
          return say('gate-msg', errBody.error || 'GSTR-3B preflight failed', 'bad');
        }
        return say('gate-msg', errBody.error || ('HTTP ' + res.status), 'bad');
      }
      var data = await res.json();
      showGSTR3B(data, period);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  function showGSTR3B(data, period) {
    var metaEl = $('gstr3b-meta');
    if (metaEl) metaEl.textContent = 'Period: ' + (data.fp || period) + ' | GSTIN: ' + (data.gstin || 'Unconfigured');

    var validation = data.validation || { ok: true, errors: [] };
    var badge = $('gstr3b-status-badge');
    var alertEl = $('gstr3b-alert');

    if (!validation.ok && validation.errors && validation.errors.length) {
      badge.textContent = 'Preflight Issues (' + validation.errors.length + ')';
      badge.className = 'badge badge-bad';
      alertEl.innerHTML = '<div class="alert-banner alert-bad"><strong>Preflight Validation Warnings:</strong><ul style="margin:4px 0 0; padding-left:20px;">' +
        validation.errors.map(function (e) {
          return '<li><strong>' + e.field + ':</strong> ' + e.message + '</li>';
        }).join('') +
      '</ul></div>';
    } else {
      badge.textContent = 'Validated & Ready';
      badge.className = 'badge badge-ok';
      alertEl.innerHTML = '';
    }

    var payload = data.data || {};
    var osupDet = payload.osup_det || {};
    var osupZero = payload.osup_zero || {};
    var nilSupplies = payload.nil_supplies || {};
    var isupRev = payload.isup_rev || {};
    var osupNonGst = payload.osup_nongst || {};
    var itcElg = payload.itc_elg || {};
    var netItc = itcElg.net_itc || {};
    var othItc = itcElg.oth || {};

    var outwardTax = (osupDet.iamt || 0) + (osupDet.camt || 0) + (osupDet.samt || 0);
    var totalItc = (netItc.iamt || 0) + (netItc.camt || 0) + (netItc.samt || 0);
    var netPayable = Math.max(0, outwardTax - totalItc);

    $('gstr3b-kpi-taxable').textContent = formatRupeesNumber(osupDet.txval || 0);
    $('gstr3b-kpi-outward-tax').textContent = formatRupeesNumber(outwardTax);
    $('gstr3b-kpi-itc').textContent = formatRupeesNumber(totalItc);
    $('gstr3b-kpi-net-payable').textContent = formatRupeesNumber(netPayable);

    // Table 3.1 Outward rows
    var outRows = [];
    function outRow(label, d, isBold) {
      return '<tr' + (isBold ? ' class="subtotal"' : '') + '>' +
        '<td>' + label + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.txval || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.iamt || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.camt || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.samt || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.csamt || 0) + '</td>' +
      '</tr>';
    }

    outRows.push(outRow('(a) Outward taxable supplies (other than zero rated, nil and exempted)', osupDet, false));
    outRows.push(outRow('(b) Outward taxable supplies (zero rated)', osupZero, false));
    outRows.push(outRow('(c) Other outward supplies (nil rated, exempted)', nilSupplies, false));
    outRows.push(outRow('(d) Inward supplies (liable to reverse charge)', isupRev, false));
    outRows.push(outRow('(e) Non-GST outward supplies', osupNonGst, false));

    var totalOutTxval = (osupDet.txval || 0) + (osupZero.txval || 0) + (nilSupplies.txval || 0) + (isupRev.txval || 0) + (osupNonGst.txval || 0);
    var totalOutIgst = (osupDet.iamt || 0) + (osupZero.iamt || 0) + (isupRev.iamt || 0);
    var totalOutCgst = (osupDet.camt || 0) + (osupZero.camt || 0) + (isupRev.camt || 0);
    var totalOutSgst = (osupDet.samt || 0) + (osupZero.samt || 0) + (isupRev.samt || 0);
    var totalOutCess = (osupDet.csamt || 0) + (osupZero.csamt || 0) + (isupRev.csamt || 0);

    outRows.push('<tr class="total">' +
      '<td><strong>Total Outward Tax Liability</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(totalOutTxval) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(totalOutIgst) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(totalOutCgst) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(totalOutSgst) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(totalOutCess) + '</strong></td>' +
    '</tr>');
    $('gstr3b-outward-rows').innerHTML = outRows.join('');

    // Table 4 ITC rows
    var itcRows = [];
    function itcRow(label, d, isBold) {
      return '<tr' + (isBold ? ' class="subtotal"' : '') + '>' +
        '<td>' + label + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.iamt || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.camt || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.samt || 0) + '</td>' +
        '<td class="r">' + formatRupeesNumber(d.csamt || 0) + '</td>' +
      '</tr>';
    }

    itcRows.push('<tr class="subtotal"><td colspan="5" style="font-weight:700;">(A) ITC AVAILABLE (WHETHER IN FULL OR IN PART)</td></tr>');
    itcRows.push(itcRow('(1) Import of Goods', itcElg.imp_goods || {}, false));
    itcRows.push(itcRow('(2) Import of Services', itcElg.imp_services || {}, false));
    itcRows.push(itcRow('(3) Inward supplies liable to reverse charge', itcElg.isrc || {}, false));
    itcRows.push(itcRow('(4) Inward supplies from ISD', itcElg.isd || {}, false));
    itcRows.push(itcRow('(5) All other ITC (Purchases &amp; Expenses)', othItc, false));

    itcRows.push('<tr class="subtotal"><td colspan="5" style="font-weight:700;">(B) ITC REVERSED</td></tr>');
    itcRows.push(itcRow('(1) As per rules 42 &amp; 43 of CGST Rules', (itcElg.inelg || {}).rul_42_43 || {}, false));
    itcRows.push(itcRow('(2) Others (e.g. Damage / Theft / Reversals)', itcElg.itc_rev || {}, false));

    itcRows.push('<tr class="total">' +
      '<td><strong>(C) NET ITC AVAILABLE (A - B)</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(netItc.iamt || 0) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(netItc.camt || 0) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(netItc.samt || 0) + '</strong></td>' +
      '<td class="r"><strong>' + formatRupeesNumber(netItc.csamt || 0) + '</strong></td>' +
    '</tr>');

    itcRows.push('<tr class="subtotal"><td colspan="5" style="font-weight:700;">(D) INELIGIBLE ITC</td></tr>');
    itcRows.push(itcRow('(1) As per section 17(5) and others', (itcElg.inelg || {}).others || {}, false));

    $('gstr3b-itc-rows').innerHTML = itcRows.join('');
    say('gate-msg', 'GSTR-3B for ' + period + ' loaded successfully', 'ok');
  }

  // ==========================================
  // 6. SALES REGISTER
  // ==========================================
  function renderSalesRegister(data) {
    var tbody = $('sales-rows');
    var docs = data.documents || [];
    if (!docs.length) return tbody.innerHTML = '<tr><td colspan="7" class="note" style="text-align:center; padding:16px;">No sales in period</td></tr>';
    tbody.innerHTML = docs.map(function (d) {
      return '<tr>' +
        '<td>' + (d.document_date ? d.document_date.split('T')[0] : '—') + '</td>' +
        '<td>' + (d.document_no || '—') + '</td>' +
        '<td>' + (d.document_ref ? d.document_ref.slice(0, 12) : '—') + '</td>' +
        '<td class="r">' + formatRupees(d.taxable_paise) + '</td>' +
        '<td class="r">' + formatRupees(d.cgst_paise) + '</td>' +
        '<td class="r">' + formatRupees(d.sgst_paise) + '</td>' +
        '<td class="r" style="font-weight:600;">' + formatRupees(d.total_paise) + '</td>' +
      '</tr>';
    }).join('');
  }

  async function loadSalesRegister() {
    var url = '/reports/sales-register' + periodParams();
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api(url);
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderSalesRegister(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  // ==========================================
  // 7. PURCHASE REGISTER
  // ==========================================
  function renderPurchaseRegister(data) {
    var tbody = $('purchase-rows');
    var purchases = data.purchases || [];
    if (!purchases.length) return tbody.innerHTML = '<tr><td colspan="7" class="note" style="text-align:center; padding:16px;">No purchases in period</td></tr>';
    tbody.innerHTML = purchases.map(function (p) {
      return '<tr>' +
        '<td>' + (p.invoice_date ? p.invoice_date.split('T')[0] : '—') + '</td>' +
        '<td>' + displayName(p.supplier_name || '—') + '</td>' +
        '<td>' + (p.supplier_inv_no || '—') + '</td>' +
        '<td class="r">' + formatRupees(p.taxable_paise) + '</td>' +
        '<td class="r">' + formatRupees(p.cgst_paise) + '</td>' +
        '<td class="r">' + formatRupees(p.sgst_paise) + '</td>' +
        '<td class="r" style="font-weight:600;">' + formatRupees(p.total_paise) + '</td>' +
      '</tr>';
    }).join('');
  }

  async function loadPurchaseRegister() {
    var url = '/reports/purchase-register' + periodParams();
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api(url);
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderPurchaseRegister(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  // ==========================================
  // 8. CASH BOOK
  // ==========================================
  function renderCashBook(data) {
    $('cb-opening').textContent = formatRupees(data.opening_paise || 0);
    var totals = data.totals || {};
    $('cb-receipts').textContent = formatRupees(totals.receipts_paise || 0);
    $('cb-payments').textContent = formatRupees(totals.payments_paise || 0);
    $('cb-closing').textContent = formatRupees(data.closing_paise || 0);

    var tbody = $('cash-rows');
    var entries = data.entries || [];
    if (!entries.length) return tbody.innerHTML = '<tr><td colspan="6" class="note" style="text-align:center; padding:16px;">No cash movements in period</td></tr>';
    tbody.innerHTML = entries.map(function (e) {
      return '<tr>' +
        '<td>' + (e.date ? e.date.split('T')[0] : '—') + '</td>' +
        '<td><span class="badge badge-neutral">' + (e.type || 'entry') + '</span></td>' +
        '<td>' + (e.ref || e.voucher_id || '—') + '</td>' +
        '<td class="r">' + (e.receipt_paise ? formatRupees(e.receipt_paise) : '—') + '</td>' +
        '<td class="r">' + (e.payment_paise ? formatRupees(e.payment_paise) : '—') + '</td>' +
        '<td class="r" style="font-weight:600;">' + formatRupees(e.running_balance_paise) + '</td>' +
      '</tr>';
    }).join('');
  }

  async function loadCashBook() {
    var url = '/reports/cash-book' + periodParams();
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api(url);
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderCashBook(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  // ==========================================
  // 9. STOCK REPORT
  // ==========================================
  function renderStockReport(data) {
    $('stock-total').textContent = formatRupees(data.totalValuePaise || 0);
    var tbody = $('stock-rows');
    var items = data.items || [];
    if (!items.length) return tbody.innerHTML = '<tr><td colspan="3" class="note" style="text-align:center; padding:16px;">No stock on hand</td></tr>';
    tbody.innerHTML = items.map(function (i) {
      return '<tr>' +
        '<td>' + displayName(i.name || i.id) + '</td>' +
        '<td class="r">' + (i.qty != null ? i.qty : 0) + ' ' + (i.unit || 'units') + '</td>' +
        '<td class="r" style="font-weight:600;">' + formatRupees(i.value_paise || 0) + '</td>' +
      '</tr>';
    }).join('');
  }

  async function loadStockReport() {
    $('refresh').textContent = 'Loading…';
    try {
      var res = await api('/reports/stock');
      if (!res.ok) return say('gate-msg', await errorText(res), 'bad');
      var data = await res.json();
      renderStockReport(data);
    } catch (err) {
      say('gate-msg', err.message, 'bad');
    } finally {
      $('refresh').textContent = 'Refresh';
    }
  }

  // ==========================================
  // EXPORTS
  // ==========================================
  function downloadGSTR(endpoint) {
    var period = getGstrPeriod();
    var url = '/reports/' + endpoint + '?period=' + period;
    fetch(apiBase + url, { headers: { Authorization: 'Bearer ' + token } })
      .then(function (r) { return r.json(); })
      .then(function (d) {
        var blob = new Blob([JSON.stringify(d, null, 2)], { type: 'application/json' });
        var a = document.createElement('a');
        a.href = URL.createObjectURL(blob);
        a.download = endpoint + '_' + period + '.json';
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        URL.revokeObjectURL(a.href);
      })
      .catch(function (e) { say('gate-msg', 'Download error: ' + e.message, 'bad'); });
  }

  function downloadReport(endpoint) {
    var url = '/reports/' + endpoint + (endpoint === 'stock' ? '' : periodParams());
    fetch(apiBase + url, { headers: { Authorization: 'Bearer ' + token } })
      .then(function (r) { return r.json(); })
      .then(function (d) {
        var blob = new Blob([JSON.stringify(d, null, 2)], { type: 'application/json' });
        var a = document.createElement('a');
        a.href = URL.createObjectURL(blob);
        a.download = endpoint + '_' + (fromInput.value || 'report') + '.json';
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        URL.revokeObjectURL(a.href);
      })
      .catch(function (e) { say('gate-msg', 'Download error: ' + e.message, 'bad'); });
  }

  // Init
  $('unlock').addEventListener('click', unlock);
  $('token').addEventListener('keydown', function (e) { if (e.key === 'Enter') unlock(); });

  return {
    formatRupees: formatRupees,
    loadTrialBalance: loadTrialBalance,
    loadProfitLoss: loadProfitLoss,
    loadBalanceSheet: loadBalanceSheet,
    loadGSTR1: loadGSTR1,
    loadGSTR3B: loadGSTR3B,
  };
})();
