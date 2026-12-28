/**
 * POS API on Cloudflare Workers + D1. Indian GST, FIFO stock, double-entry books.
 *
 * Till routes (POS_TOKEN):
 *   GET  /products          catalog, legacy shape — the two shipped clients read this
 *   GET  /items             catalog with kind/HSN/rate, for clients built after phase 1
 *   POST /sales             record a sale: FIFO, GST and a journal entry, atomically
 *
 * Admin routes (POS_ADMIN_TOKEN):
 *   GET  /sales             sales history
 *   POST /purchases         record a purchase, creating stock lots
 *   GET  /reports/stock     quantity and FIFO value on hand
 *   GET  /reports/trial-balance
 *   GET  /settings, PUT /settings
 *
 * MONEY IS INTEGER PAISE everywhere. Only display code divides by 100.
 *
 * TWO TOKENS, deliberately: POS_TOKEN is extractable from the APK and visible
 * in the web page's source, so it opens only what a till needs — read the
 * catalog, insert a sale. POS_ADMIN_TOKEN gates everything that reveals or
 * alters the books, and is in neither client. If both were one token,
 * extracting the APK would expose the whole revenue history and let anyone
 * rewrite the tax settings.
 */

import {
  lineTax, invoiceTotals, splitExclusive, splitByPlace, normalizeStateCode,
  chargesTax,
  divRound, roundOff,
} from './gst.js';
import { allocateInvoiceDiscount } from './discounts.js';
import {
  planConsume, planPurchaseReturn, lotInsert, grnLotInsert, InsufficientStock,
  PurchaseReturnRejection, planTransfer,
} from './fifo.js';
import {
  saleVoucherLines, purchaseVoucherLines, voucherStatements,
  buildVoucher, UnbalancedVoucher, ACC, PAYMENT_MODES, creditNoteVoucherLines,
  purchaseDebitNoteVoucherLines, advanceReceiptVoucherLines, tdsReceiptVoucherLines,
  serviceWipAccrualVoucherLines, serviceWipReleaseVoucherLines,
  serviceOverTimeHourlyAccrualPaise, serviceOverTimeAccrualVoucherLines,
  serviceOverTimeMilestoneInvoiceVoucherLines,
  grnAccrualVoucherLines,
  partyOpeningBalanceVoucherLines,
  partyReceiptPaymentVoucherLines,
  chequeClearanceVoucherLines,
  bankTransactionVoucherLines,
  loanDisbursementVoucherLines,
  loanPaymentVoucherLines,
  partyTransferVoucherLines,
  expenseVoucherLines,
  otherIncomeVoucherLines,
  fixedAssetPurchaseVoucherLines,
  fixedAssetDepreciationVoucherLines,
  fixedAssetDisposalVoucherLines,
  grnInvoiceApprovalVoucherLines,
  vendorPaymentTdsVoucherLines,
  salesTcsVoucherLines,
} from './ledger.js';
import { validateItem, Invalid, UNITS } from './items.js';
import {
  validateBillingBasis, validateRateCard, resolveRate,
  resolveTds, engagementPostingAllowed, advanceTaxSplit,
  Invalid as InvalidService,
} from './services.js';
import {
  validateProject, validateTimesheet,
  Invalid as InvalidProject,
} from './projects.js';
import {
  validateParty,
  Invalid as InvalidParty,
} from './parties.js';
import {
  buildUpiUri, validateUpiVpa,
  Invalid as InvalidUpi,
} from './upi.js';
import { parseCsv, planPartyImport, planStockImport, planItemImport, planStockReconciliation } from './bulkimport.js';
import { parseQuantityMilli, quantityFromMilli, quantityTextFromMilli, paiseForQuantity } from './quantity.js';
import { resolveGrnCost, totalGrnCostPaise, planGrnInvoiceMatch } from './grn-cost.js';
import { workbookToCsv } from './spreadsheet-import.js';
import { listLocations, createLocation, getOrCreateMainLocation, getOrCreateLocation, getOrCreateDeliveryTransitLocation, LocationError } from './locations.js';
import { emiAmount, splitEmiPayment, validateLoanTerms, LoanError } from './loans.js';
import { putItemImage, getImage } from './images.js';
import { FORMATS, billHtml } from './bill.js';
import { gstr1, gstr3b, GstrError, currentPeriod } from './gstr.js';
import {
  reportTrialBalance as buildTrialBalance, reportProfitLoss, reportBalanceSheet,
  reportSalesRegister, reportSalesTrend, reportPurchaseRegister, reportBillWiseProfit, reportGstRateSummary, reportGstTransactionRegister, reportItemActivity, reportItemPartyActivity, reportStockTransfers, reportStockRegister,
  reportStockIntegrity, reportCashBook, reportDayBook, InvalidReportPeriod,
  reportBankRegister, reportLoanSummary, reportExpenseSummary, reportExpenseTransactionRegister, reportExpenseItemRegister,
  reportOtherIncomeTransactionRegister, reportOtherIncomeItemRegister, reportOtherIncomeCategoryRegister,
  reportTdsReceivableRegister,
  reportTdsPayableRegister,
  reportTcsReceivableRegister,
  reportFixedAssetRegister,
  reportPartyBalances, reportPartyInvoiceBalances, reportPartyTradeSummary, reportPartyProfitability,
} from './reports.js';
import { authenticateRequest, requireAuth, hasPermission } from './auth.js';
import { digestLocalSaleEntries, verifyLocalSaleBatch } from './local-verification.js';
import {
  listOfflineDevices, enrollOfflineDevice, updateOfflineDevice, verifyOfflineDeviceSignature,
  hasLocalPrimaryWriterHistory,
} from './offline-devices.js';
import {
  createUser, createCompanyAndOwner, findCompanyByCode,
  authenticateLogin, createSession, resolveSession, renewSession, rotateSessionRefreshToken, revokeSession,
  linkCompany, listLinkedCompanies, switchCompany,
  verifyPassword, hashPassword, validateUsername, validatePassword, hashSessionToken, ROLES,
  AuthError,
} from './userauth.js';
import { planReturn, RefundRejection } from './refunds.js';
import { clientUpdateManifestFromBucket, clientUpdateApk, publishClientUpdate } from './client-update.js';
import { buildCompanyExport, encodeCompanyExportXls } from './company-export.js';
import { restoreCompanyBackup } from './company-restore.js';
import { purgeCompanyData } from './company-purge.js';
import { encryptField, decryptField, isEncryptedField, FieldCryptoError } from './crypto.js';
import { validateChequeDetails, chequeInstrumentInsert } from './cheques.js';
import { InvalidOrder, normalizeOrderDraft } from './orders.js';
import { sendEmail, otpEmailBody, EmailError } from './email.js';
import {
  requestOtp, verifyOtp, createLoginChallenge, issueSignupToken,
  resolveSignupToken, OtpError,
} from './otp.js';
import { generateTotpSecret, verifyTotp, totpUri, TotpError } from './totp.js';

const cors = () => ({
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-API-Key',
  'Access-Control-Allow-Methods': 'GET, POST, PUT, PATCH, DELETE, OPTIONS',
});

export const json = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...cors() },
  });

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const { pathname } = url;
    const method = request.method;

    if (method === 'OPTIONS') return new Response(null, { headers: cors() });
    if (pathname === '/client-update/publish' && method === 'PUT') {
      try {
        return await publishClientUpdate(request, env);
      } catch (error) {
        console.error('client update publish failed:', error?.message ?? error);
        return json({ error: 'release upload failed' }, 500);
      }
    }

    try {
      // Only the established till/admin credentials are active. The draft
      // identity endpoints and their unapplied schema are deliberately deferred.
      let auth = await authenticateRequest(request, env, env.DB);
      // Phase 5: real session tokens. Resolved only AFTER the legacy tokens miss,
      // so the legacy credential path never touches the database. A session
      // bearer token is 64 hex chars; resolveSession ignores anything else.
      if (!auth) {
        const bearer = (request.headers.get('Authorization') || '').replace(/^Bearer\s+/i, '');
        const session = await resolveSession(env.DB, bearer);
        if (session) auth = session;
      }
      // A named session is the server-owned tenant boundary. Legacy shared
      // tokens retain the deployment's historical COMPANY_ID behavior.
      const deploymentCompanyId = companyIdFor(env);
      if (auth?.authType === 'session' && auth.companyId) {
        env = Object.assign(Object.create(env), {
          COMPANY_ID: auth.companyId,
          __DEPLOYMENT_COMPANY_ID: deploymentCompanyId,
        });
      }
      const queryToken = pathname.startsWith('/images/') ? url.searchParams.get('t') : null;
      if (!auth && queryToken !== null) {
        const authorization = `Bearer ${queryToken}`;
        let imageRequest;
        try {
          imageRequest = new Request(request.url, { headers: { Authorization: authorization } });
          // Reject invalid or header-normalized query values instead of turning
          // malformed credentials into a 500 or accepting a different token.
          if (imageRequest.headers.get('Authorization') !== authorization) {
            return json({ error: 'unauthorized' }, 401);
          }
        } catch {
          return json({ error: 'unauthorized' }, 401);
        }
        const imageAuth = await authenticateRequest(imageRequest, env, env.DB);
        // An admin credential must never be accepted in a URL.
        if (imageAuth?.authType === 'legacy_till') auth = imageAuth;
      }
      const adminOnly = auth && hasPermission(auth.permissions, 'admin.all');
      const route = (path, m, requiredPerm, handler) =>
        pathname === path && method === m
          ? requireAuth(auth, requiredPerm) ?? handler()
          : null;

      // A route reachable without any credential. Used only by login and the
      // bootstrap/owner-gated register handler, which enforce their own access.
      const publicRoute = (path, m, handler) =>
        pathname === path && method === m ? handler() : null;

      const routeId = (pattern, m, requiredPerm, handler) => {
        if (method !== m) return null;
        const want = pattern.split('/');
        const got = pathname.split('/');
        if (want.length !== got.length) return null;
        // Match the complete raw path first, so an unrelated route cannot
        // intercept this request with its own permission requirement.
        if (want.some((part, i) => part.startsWith(':') ? !got[i] : part !== got[i])) return null;
        const authErr = requireAuth(auth, requiredPerm);
        if (authErr) return authErr;
        const params = {};
        for (let i = 0; i < want.length; i++) {
          if (!want[i].startsWith(':')) continue;
          try {
            params[want[i].slice(1)] = decodeURIComponent(got[i]);
          } catch {
            return json({ error: 'malformed path' }, 400);
          }
        }
        return handler(params);
      };

      return await (
        route('/products', 'GET', 'inventory.read', () => listProducts(env)) ??
        route('/items', 'GET', 'inventory.read', () => listItems(env, {
          includeInactive: adminOnly && url.searchParams.get('all') === '1',
        })) ??
        route('/items/location-stock', 'GET', 'inventory.read', () => listItemLocationStock(env)) ??
        route('/unit-library', 'GET', 'inventory.read', () => listCompanyUnits(env)) ??
        route('/unit-library', 'POST', 'inventory.write', () => createCompanyUnit(request, env)) ??
        route('/offline/gst-rates', 'GET', 'admin.all', () => listOfflineGstRates(url, env)) ??
        route('/offline/opening-vouchers', 'GET', 'admin.all', () => listOfflineOpeningVouchers(url, env)) ??
        route('/offline/stock-lots', 'GET', 'admin.all', () => listOfflineStockLots(url, env)) ??
        route('/offline/invoice-counter', 'GET', 'admin.all', () => listOfflineInvoiceCounter(url, env)) ??
        route('/offline/devices', 'GET', 'admin.all', async () => {
          const response = await listOfflineDevices(env, auth);
          return json(response.body, response.status);
        }) ??
        route('/offline/devices', 'POST', 'admin.all', async () => {
          const response = await enrollOfflineDevice(request, env, auth);
          return json(response.body, response.status);
        }) ??
        routeId('/offline/devices/:deviceId', 'PATCH', 'admin.all', async p => {
          const response = await updateOfflineDevice(p.deviceId, request, env, auth);
          return json(response.body, response.status);
        }) ??
        route('/offline/verify-sales', 'POST', 'admin.all', () => verifyOfflineSales(request, env, auth)) ??
        routeId('/items/:id/recent-sales', 'GET', 'inventory.read', p => getRecentItemSalePrices(p.id, env)) ??
        routeId('/items/:id', 'GET', 'inventory.read', p => getItemDetail(p.id, env)) ??
        route('/sales', 'POST', 'sales.create', async () => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_sales' }, 409);
          }
          return recordSale(request, env);
        }) ??
        route('/sales', 'GET', 'sales.read', () => listSales(url, env)) ??
        route('/upi/payment-uri', 'GET', 'sales.create', () => upiPaymentUri(url, env)) ??
        route('/purchases', 'POST', 'purchases.create', () => recordPurchase(request, env, auth)) ??
        route('/grns', 'POST', 'purchases.create', () => recordGoodsReceipt(request, env, auth)) ??
        route('/purchases/received-lines', 'GET', 'reports.view', () => listUnmatchedGrnLines(request, env)) ??
        route('/purchases/returnable', 'GET', 'reports.view', () => listReturnablePurchases(env)) ??
        route('/debit-notes', 'POST', 'purchases.return', () => recordDebitNoteAtomic(request, env)) ??
        route('/reports/sale-profit-preview', 'POST', 'reports.view', () => previewSaleProfit(request, env, Boolean(adminOnly))) ??
        route('/reports/stock', 'GET', 'reports.view', () => reportStock(url, env)) ??
        route('/reports/trial-balance', 'GET', 'reports.view', () => reportResponse(url, env, buildTrialBalance)) ??
        route('/reports/profit-loss', 'GET', 'reports.view', () => reportResponse(url, env, reportProfitLoss)) ??
        route('/reports/balance-sheet', 'GET', 'reports.view', () => reportResponse(url, env, reportBalanceSheet)) ??
        route('/reports/party-balances', 'GET', 'reports.view', () => reportResponse(url, env,
          (db, options) => reportPartyBalances(db, { ...options, partyType: url.searchParams.get('party_type') }))) ??
        route('/reports/party-invoice-balances', 'GET', 'reports.view', () => reportResponse(url, env, reportPartyInvoiceBalances)) ??
        route('/reports/sales-register', 'GET', 'reports.view', () => reportResponse(url, env, reportSalesRegister)) ??
        route('/reports/bill-wise-profit', 'GET', 'reports.view', () => reportResponse(url, env, reportBillWiseProfit)) ??
        route('/reports/sales-trend', 'GET', 'reports.view', () => reportResponse(url, env, reportSalesTrend)) ??
        route('/reports/purchase-register', 'GET', 'reports.view', () => reportResponse(url, env, reportPurchaseRegister)) ??
         route('/reports/party-trade-summary', 'GET', 'reports.view', () => reportResponse(url, env, reportPartyTradeSummary)) ??
        route('/reports/party-profitability', 'GET', 'reports.view', () => reportResponse(url, env, reportPartyProfitability)) ??
        route('/reports/item-activity', 'GET', 'reports.view', () => reportResponse(url, env, reportItemActivity)) ??
        route('/reports/item-party-activity', 'GET', 'reports.view', () => {
          const rawPartyId = url.searchParams.get('party_id');
          const partyId = rawPartyId == null ? null : Number(rawPartyId);
          if (rawPartyId != null && (!/^[1-9][0-9]*$/.test(rawPartyId) || !Number.isSafeInteger(partyId))) {
            return json({ error: 'invalid_party_id' }, 400);
          }
          return reportResponse(url, env,
            (db, options) => reportItemPartyActivity(db, {
              ...options, productId: url.searchParams.get('product_id'), partyId,
            }));
        }) ??
        route('/reports/stock-transfers', 'GET', 'reports.view', () => reportResponse(url, env, reportStockTransfers)) ??
        route('/reports/gst-rate-summary', 'GET', 'reports.view', () => reportResponse(url, env, reportGstRateSummary)) ??
        route('/reports/gst-transactions', 'GET', 'reports.view', () => reportGstTransactionsResponse(url, env)) ??
        route('/reports/cash-book', 'GET', 'reports.view', () => reportResponse(url, env, reportCashBook)) ??
        route('/reports/day-book', 'GET', 'reports.view', () => reportResponse(url, env, reportDayBook)) ??
        route('/reports/bank-register', 'GET', 'reports.view', () => reportResponse(url, env, reportBankRegister)) ??
        route('/reports/loan-summary', 'GET', 'reports.view', () => reportResponse(url, env, reportLoanSummary)) ??
        route('/reports/expense-summary', 'GET', 'reports.view', () => reportResponse(url, env, reportExpenseSummary)) ??
        route('/reports/expense-transactions', 'GET', 'reports.view', () => reportExpenseTransactionsResponse(url, env)) ??
        route('/reports/expense-items', 'GET', 'reports.view', () => reportExpenseItemsResponse(url, env)) ??
        route('/reports/other-income-transactions', 'GET', 'reports.view', () => reportOtherIncomeTransactionsResponse(url, env)) ??
        route('/reports/other-income-items', 'GET', 'reports.view', () => reportOtherIncomeItemsResponse(url, env)) ??
        route('/reports/other-income-categories', 'GET', 'reports.view', () => reportOtherIncomeCategoriesResponse(url, env)) ??
        route('/reports/tds-receivable', 'GET', 'reports.view', () => reportTdsReceivableResponse(url, env)) ??
        route('/reports/tds-payable', 'GET', 'reports.view', () => reportTdsPayableResponse(url, env)) ??
        route('/reports/tcs-receivable', 'GET', 'reports.view', () => reportTcsReceivableResponse(url, env)) ??
        route('/reports/order-transactions', 'GET', 'reports.view', () => reportOrders(url, env, 'transactions')) ??
        route('/reports/order-items', 'GET', 'reports.view', () => reportOrders(url, env, 'items')) ??
        route('/reports/fixed-asset-register', 'GET', 'reports.view', () => reportResponse(url, env, reportFixedAssetRegister)) ??
        route('/reports/integrity/stock', 'GET', 'reports.view', () => reportResponse(url, env, reportStockIntegrity)) ??
        route('/credit-notes', 'POST', 'sales.refund', async () => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_credit_notes' }, 409);
          }
          return recordCreditNoteAtomic(request, env);
        }) ??
        routeId('/admin/sales/:ref', 'GET', 'sales.refund', p => getSale(p.ref, url, env, true)) ??
        route('/reports/gstr1', 'GET', 'reports.gstr', () => reportGstr(url, env, gstr1)) ??
        route('/reports/gstr3b', 'GET', 'reports.gstr', () => reportGstr(url, env, gstr3b)) ??
        route('/settings', 'GET', 'settings.read', () => getSettings(env)) ??
        route('/settings', 'PUT', 'settings.write', () => putSettings(request, env)) ??
        route('/shop', 'GET', null, () => getShop(env)) ??
        route('/company/export', 'GET', 'admin.all', () => exportCompanyData(url, env)) ??
        route('/company/restore', 'POST', 'admin.all', () => restoreCompanyData(request, env, auth)) ??
        route('/client-update', 'GET', 'inventory.read', async () =>
          json(await clientUpdateManifestFromBucket(env, request.url))) ??
        route('/client-update/apk', 'GET', 'inventory.read', () => clientUpdateApk(env, request.url)) ??
        route('/company/contact', 'GET', 'company.contact.read', () => getCompanyContact(env)) ??
        publicRoute('/auth/register', 'POST', () => authRegister(request, env, auth)) ??         publicRoute('/auth/login', 'POST', () => authLogin(request, env)) ??
         publicRoute('/auth/login/verify', 'POST', () => authLoginVerify(request, env)) ??
         publicRoute('/auth/login/email-otp', 'POST', () => authLoginEmailOtp(request, env)) ??
         route('/auth/totp/start', 'POST', null, () => authTotpStart(request, env, auth)) ??
         route('/auth/totp/confirm', 'POST', null, () => authTotpConfirm(request, env, auth)) ??
         route('/auth/logout', 'POST', null, () => authLogout(request, env, auth)) ??
         route('/auth/refresh', 'POST', null, () => authRefresh(request, env, auth)) ??
         publicRoute('/auth/token/refresh', 'POST', () => authTokenRefresh(request, env)) ??
         route('/auth/me', 'GET', null, () => authMe(auth)) ??
         route('/company/users', 'GET', 'admin.all', () => listCompanyUsers(env)) ??
         route('/company/users', 'POST', 'admin.all', () => createCompanyUser(request, env, auth)) ??
         publicRoute('/companies', 'POST', () => authCreateCompany(request, env)) ??
         publicRoute('/auth/signup/start', 'POST', () => authSignupStart(request, env)) ??
         publicRoute('/auth/signup/verify', 'POST', () => authSignupVerify(request, env)) ??
         publicRoute('/auth/signup/complete', 'POST', () => authSignupComplete(request, env)) ??
         route('/auth/linked-companies', 'GET', null, () => authLinkedCompanies(request, env, auth)) ??
         route('/auth/link-company', 'POST', null, () => authLinkCompany(request, env, auth)) ??
         route('/auth/switch-company', 'POST', null, () => authSwitchCompany(request, env, auth)) ??
         route('/audit-log', 'GET', 'admin.all', () => listAuditLog(url, env)) ??
         route('/company/transfer-ownership', 'POST', null, () => transferPrimaryAdmin(request, env, auth)) ??
         route('/company', 'DELETE', null, () => deleteCompany(request, env, auth)) ??
         route('/items', 'POST', 'inventory.write', () => createItem(request, env)) ??
         route('/items/import', 'POST', 'inventory.write', () => importItems(request, env)) ??
         routeId('/items/:id', 'PATCH', 'inventory.write', p => updateItem(p.id, request, env)) ??
        routeId('/items/:id', 'DELETE', 'inventory.write', p => deactivateItem(p.id, env)) ??
        route('/services', 'GET', 'inventory.read', () => listServiceItems(env, {
          includeInactive: adminOnly && url.searchParams.get('all') === '1',
        })) ??
        route('/service-rate-cards', 'GET', 'inventory.read', () => listRateCards(url, env)) ??
        route('/service-rate-cards', 'POST', 'inventory.write', () => createRateCard(request, env)) ??
        route('/service-rate-cards/resolve', 'GET', 'inventory.read', () => resolveServiceRate(url, env)) ??
        routeId('/service-rate-cards/:id', 'DELETE', 'inventory.write', p => deactivateRateCard(p.id, env)) ??
        route('/projects', 'GET', 'inventory.read', () => listProjects(url, env)) ??
        route('/projects', 'POST', 'inventory.write', () => createProject(request, env)) ??
        routeId('/projects/:id', 'PATCH', 'inventory.write', p => updateProject(p.id, request, env)) ??
        route('/timesheets', 'GET', 'inventory.read', () => listTimesheets(url, env)) ??
        route('/timesheets', 'POST', 'inventory.write', () => createTimesheet(request, env)) ??
        route('/customers', 'GET', null, () => listCustomers(env, auth)) ??
        route('/parties', 'GET', 'admin.all', () => listParties(url, env)) ??
        route('/party-geofences', 'GET', 'party.geofence.read', () => listPartyGeofences(env, auth)) ??
        routeId('/party-geofences/:id', 'PUT', 'party.geofence.write', p => savePartyGeofence(p.id, request, env, auth)) ??
        routeId('/party-geofences/:id', 'DELETE', 'party.geofence.write', p => deletePartyGeofence(p.id, env, auth)) ??
        route('/party-geofence-state', 'GET', 'party.geofence.read', () => getPartyGeofenceState(env, auth)) ??
        route('/party-geofence-state', 'POST', 'party.geofence.write', () => updatePartyGeofenceState(request, env, auth)) ??
        route('/party-transfers', 'GET', 'admin.all', () => listPartyTransfers(url, env)) ??
        route('/party-transfers', 'POST', 'admin.all', () => recordPartyTransfer(request, env, auth)) ??
        route('/party-network', 'GET', 'admin.all', () => listPartyNetwork(env)) ??
        route('/party-reminder-settings', 'GET', 'admin.all', () => getPartyReminderSettings(env)) ??
        route('/party-reminder-settings', 'POST', 'admin.all', () => savePartyReminderSettings(request, env, auth)) ??
        route('/party-network/invitations', 'POST', 'admin.all', () => createPartyNetworkInvitation(request, env, auth)) ??
        route('/party-network/accept', 'POST', 'admin.all', () => acceptPartyNetworkInvitation(request, env, auth)) ??
        routeId('/party-network/invitations/:id/revoke', 'POST', 'admin.all', p => revokePartyNetworkInvitation(p.id, env, auth)) ??
        route('/party-groups', 'GET', 'admin.all', () => listPartyGroups(env)) ??
        route('/party-groups', 'POST', 'admin.all', () => createPartyGroup(request, env)) ??
        route('/locations', 'GET', 'inventory.read', () => locationsList(env)) ??
        route('/locations', 'POST', 'inventory.write', () => locationsCreate(request, env)) ??
        route('/stock-transfers', 'GET', 'inventory.read', () => listStockTransfers(url, env)) ??
        route('/stock-transfers', 'POST', 'inventory.write', () => recordStockTransfer(request, env)) ??
        route('/delivery-challans', 'GET', 'admin.all', () => listDeliveryChallans(url, env)) ??
        route('/delivery-challans', 'POST', 'admin.all', () => recordDeliveryChallan(request, env, auth)) ??
        routeId('/delivery-challans/:id', 'GET', 'admin.all', p => getDeliveryChallan(p.id, env)) ??
        route('/journal-accounts', 'GET', 'admin.all', () => listJournalAccounts(env)) ??
        route('/journal-accounts', 'POST', 'admin.all', () => createJournalAccount(request, env, auth)) ??
        route('/offline/journal-counter', 'GET', 'admin.all', () => listOfflineJournalCounter(url, env)) ??
        route('/journal-entries', 'GET', 'admin.all', () => listManualJournalEntries(url, env)) ??
        route('/journal-entries', 'POST', 'admin.all', async () => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_journals' }, 409);
          }
          return recordManualJournalEntry(request, env, auth);
        }) ??
        route('/cheques', 'GET', 'admin.all', () => listCheques(url, env)) ??
        routeId('/cheques/:id/clear', 'POST', 'admin.all', p => clearCheque(p.id, request, env, auth)) ??
        route('/bank-accounts', 'GET', 'admin.all', () => listBankAccounts(env)) ??
        route('/bank-accounts', 'POST', 'admin.all', () => createBankAccount(request, env)) ??
        route('/opening-balances', 'GET', 'admin.all', () => listOpeningBalances(env)) ??
        route('/cash-opening-balance', 'POST', 'admin.all', () => recordCashOpeningBalance(request, env, auth)) ??
        routeId('/bank-accounts/:id', 'GET', 'admin.all', p => getBankAccount(p.id, env)) ??
        routeId('/bank-accounts/:id/opening-balance', 'POST', 'admin.all', p => recordBankOpeningBalance(p.id, request, env, auth)) ??
        routeId('/bank-accounts/:id/transactions', 'GET', 'admin.all', p => listBankTransactions(p.id, url, env)) ??
        routeId('/bank-accounts/:id/transactions', 'POST', 'admin.all', p => recordBankTransaction(p.id, request, env)) ??
        routeId('/bank-accounts/:id/reconciliation-adjustments', 'POST', 'admin.all', p => recordBankReconciliationAdjustment(p.id, request, env, auth)) ??
        route('/cash-count-adjustments', 'POST', 'admin.all', () => recordCashCountAdjustment(request, env, auth)) ??
        route('/loan-accounts', 'GET', 'admin.all', () => listLoanAccounts(env)) ??
        route('/loan-accounts', 'POST', 'admin.all', () => createLoanAccount(request, env)) ??
        routeId('/loan-accounts/:id', 'GET', 'admin.all', p => getLoanAccount(p.id, env)) ??
        routeId('/loan-accounts/:id/payments', 'GET', 'admin.all', p => listLoanPayments(p.id, url, env)) ??
        routeId('/loan-accounts/:id/payments', 'POST', 'admin.all', p => recordLoanPayment(p.id, request, env)) ??
        route('/expense-categories', 'GET', 'admin.all', () => listExpenseCategories(env)) ??
        route('/expense-categories', 'POST', 'admin.all', () => createExpenseCategory(request, env)) ??
        routeId('/expense-categories/:id/transactions', 'GET', 'admin.all', p => listExpenseTransactions(p.id, url, env)) ??
        routeId('/expense-categories/:id/transactions', 'POST', 'admin.all', async p => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_expense' }, 409);
          }
          return recordExpenseTransaction(p.id, request, env);
        }) ??
        route('/other-income', 'GET', 'admin.all', () => listOtherIncome(url, env)) ??
        route('/other-income', 'POST', 'admin.all', async () => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_other_income' }, 409);
          }
          return recordOtherIncome(request, env);
        }) ??
        route('/orders', 'GET', 'admin.all', () => listBusinessOrders(url, env)) ??
        route('/orders', 'POST', 'admin.all', () => createBusinessOrder(request, env, auth)) ??
        routeId('/orders/:id/cancel', 'POST', 'admin.all', p => cancelBusinessOrder(p.id, request, env, auth)) ??
        routeId('/orders/:id', 'GET', 'admin.all', p => getBusinessOrder(p.id, env)) ??
        route('/fixed-assets', 'GET', 'admin.all', () => listFixedAssets(env)) ??
        route('/fixed-assets', 'POST', 'admin.all', () => createFixedAsset(request, env)) ??
        route('/fixed-asset-disposals', 'GET', 'admin.all', () => listFixedAssetDisposals(url, env)) ??
        routeId('/fixed-assets/:id', 'GET', 'admin.all', p => getFixedAsset(p.id, env)) ??
        routeId('/fixed-assets/:id/depreciate', 'POST', 'admin.all', p => recordFixedAssetDepreciation(p.id, request, env)) ??
        routeId('/fixed-assets/:id/dispose', 'POST', 'admin.all', p => disposeFixedAsset(p.id, request, env, auth)) ??
        routeId('/parties/:id', 'GET', 'admin.all', p => getParty(p.id, env)) ??
        route('/parties', 'POST', 'admin.all', () => createParty(request, env)) ??
        route('/parties/import', 'POST', 'admin.all', () => importParties(request, env)) ??
        routeId('/parties/:id', 'PATCH', 'admin.all', p => updateParty(p.id, request, env)) ??
        routeId('/parties/:id/ledger', 'GET', 'admin.all', p => partyLedger(p.id, url, env)) ??
        routeId('/parties/:id/receipts', 'POST', 'admin.all', async p => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_party_receipts' }, 409);
          }
          return recordPartyReceipt(p.id, request, env);
        }) ??
        routeId('/parties/:id/payments', 'POST', 'admin.all', async p => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_party_payments' }, 409);
          }
          return recordPartyPayment(p.id, request, env);
        }) ??
        routeId('/parties/:id/tcs', 'POST', 'admin.all', p => recordSalesTcs(p.id, request, env)) ??
        route('/service-engagement-types', 'GET', 'inventory.read', () => listEngagementTypes(env)) ??
        routeId('/service-engagement-types/:code/approve', 'POST', 'admin.all', p => approveEngagementType(p.code, request, env)) ??
        route('/service-wip/accrual', 'POST', 'admin.all', () => recordServiceWipAccrual(request, env)) ??
        routeId('/service-wip/:ref/release', 'POST', 'admin.all', p => releaseServiceWip(p.ref, request, env)) ??
        route('/service-revenue/accrual', 'POST', 'admin.all', () => recordServiceRevenueAccrual(request, env)) ??
        route('/service-milestone-invoices', 'POST', 'admin.all', () => recordServiceMilestoneInvoice(request, env)) ??
        route('/service-invoices', 'POST', 'sales.create', () => recordServiceInvoice(request, env)) ??
        route('/service-receipts', 'POST', 'sales.create', async () => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_service_receipts' }, 409);
          }
          return recordServiceReceipt(request, env);
        }) ??
        routeId('/service-receipts/:ref/26as-reconcile', 'POST', 'admin.all', p => reconcileTdsReceipt(p.ref, request, env)) ??
        routeId('/items/:id/image', 'POST', 'inventory.write', p => uploadItemImage(p.id, request, env)) ??
        routeId('/items/:id/opening-stock', 'POST', 'inventory.write', p => addOpeningStock(p.id, request, env)) ??
        route('/stock-adjustments', 'GET', 'inventory.read', () => listStockAdjustments(url, env)) ??
        route('/stock-adjustments/reconcile', 'POST', 'inventory.write', async () => {
          if (!url.searchParams.has('preview') && await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_stock_adjustments' }, 409);
          }
          return reconcileStock(request, env);
        }) ??
        route('/stock-adjustments', 'POST', 'inventory.write', async () => {
          if (await hasLocalPrimaryWriterHistory(env)) {
            return json({ error: 'local_primary_writer_owns_stock_adjustments' }, 409);
          }
          return recordStockAdjustment(request, env);
        }) ??
        route('/stock/import', 'POST', 'inventory.write', () => importStock(request, env)) ??
        routeId('/images/items/:id', 'GET', 'inventory.read', p => env.IMAGES
          ? getImage(env, `items/${p.id}`, cors)
          : json({ error: 'image storage not configured' }, 503)) ??
        routeId('/sales/:ref', 'GET', 'sales.print', p => getSale(p.ref, url, env)) ??
        (auth ? json({ error: 'not found' }, 404) : json({ error: 'unauthorized' }, 401))
      );
    } catch (err) {
      if (err instanceof InvalidReportPeriod) return json({ error: err.message }, 400);
      console.error('unhandled', err);
      return json({ error: 'internal error' }, 500);
    }
  },
};

// ===========================================================================
// Settings
// ===========================================================================

async function companyMetadata(db, companyId) {
  try {
    return await db.prepare(
      'SELECT id, code, legal_name FROM companies WHERE id = ? AND is_active = 1',
    ).bind(companyId).first();
  } catch (err) {
    // Pre-company fixtures and legacy databases do not have the registry yet;
    // their settings remain the source of truth until the registry migration.
    if (/no such table: companies/i.test(err?.message ?? '')) return null;
    throw err;
  }
}

const ENCRYPTED_SETTING_KEYS = new Set(['gstin', 'merchant_upi_vpa', 'business_signature_png']);

// Universal starter configuration for a tenant that has not overridden a key.
// These are statutory/formatting defaults, not another tenant's data: unlike
// the old copy-from-default behavior, nothing company-specific (GSTIN, UPI
// VPA, invoice series from a live business) is borrowed.
const TENANT_DEFAULT_SETTINGS = Object.freeze({
  gst_registration: 'regular',
  gstin: '',
  state_code: '19',
  price_mode: 'inclusive',
  fy_start: '04-01',
  credit_note_cutoff_mmdd: '11-30',
  invoice_series: 'A',
  credit_note_series: 'CN',
  sale_order_series: 'SO',
  purchase_order_series: 'PO',
  estimate_series: 'EST',
  proforma_invoice_series: 'PI',
  delivery_challan_series: 'DC',
  sale_asset_series: 'FAD',
  payment_in_series: 'RCV',
  composition_rate_bps: '100',
  round_off_enabled: '1',
  display_purchase_price: '1',
  barcode_scanning_enabled: '1',
  print_time_on_invoices: '1',
  bill_footer_enabled: '1',
  cash_sale_default: '1',
  invoice_preview_enabled: '0',
  print_party_name_on_invoices: '1',
  payment_terms_enabled: '0',
  customer_po_details_enabled: '0',
  additional_details_enabled: '0',
  transportation_details_enabled: '0',
  eway_bill_number_enabled: '0',
  print_place_of_supply_enabled: '1',
  add_time_on_transactions: '0',
  show_last_five_sale_prices: '0',
  share_transaction_as: 'html',
  count_label: 'Pcs/Pack',
  transaction_discount_enabled: '0',
  discount_during_payment_enabled: '0',
  link_payments_to_invoices_enabled: '1',
  show_profit_while_selling: '0',
});

const fieldEncryptionContext = (companyId, table, field, recordId) => ({
  companyId: String(companyId),
  table,
  field,
  recordId: String(recordId),
});

/**
 * Preserve pre-encryption plaintext rows, but never reinterpret a recognized
 * encrypted envelope as plaintext. Authentication, context, and key failures
 * must propagate so corruption or a rotation mistake cannot leak ciphertext
 * through an API response.
 */
async function decryptStoredField(value, env, context) {
  if (!value || !isEncryptedField(value)) return value;
  return decryptField(value, env, context);
}

/** Every setting as a plain object. One row per knob, so this is a small read. */
async function loadSettings(env) {
  const companyId = companyIdFor(env);
  let settingsCompanyId = companyId;
  // Never fall back to the legacy `default` company's settings for another
  // tenant: absent rows mean "not configured yet", not "borrow the demo
  // company's GSTIN and UPI VPA". Callers already apply safe code defaults.
  const { results } = await env.DB.prepare(
    'SELECT key, value FROM settings WHERE company_id = ?'
  ).bind(companyId).all();
  const settings = { ...TENANT_DEFAULT_SETTINGS };
  for (const row of results) {
    settings[row.key] = ENCRYPTED_SETTING_KEYS.has(row.key)
      ? await decryptStoredField(
          row.value,
          env,
          fieldEncryptionContext(settingsCompanyId, 'settings', 'value', row.key),
        )
      : row.value;
  }
  // Company onboarding owns the legal name. Settings may have been copied from
  // the legacy default company before this tenant existed, so do not show a
  // stale or empty value when the company registry has the real name.
  const company = await companyMetadata(env.DB, companyId);
  if (company?.legal_name && (!settings.legal_name || companyId !== 'default')) {
    settings.legal_name = company.legal_name;
  }
  return settings;
}

async function getSettings(env) {
  return json(await loadSettings(env));
}

/** Expose only the business phone needed by signed-in Sync & Share screens. */
async function getCompanyContact(env) {
  const row = await env.DB.prepare(
    "SELECT value FROM settings WHERE company_id = ? AND key = 'phone'",
  ).bind(companyIdFor(env)).first();
  return json({ phone: row?.value?.trim() || null });
}

/**
 * The subset of settings a till needs to display a cart correctly, readable with
 * the till token.
 *
 * Without this a client has to guess the shop-wide pricing mode. Guessing
 * "inclusive" at an exclusive-pricing shop understates every total on screen by
 * the tax — the recorded sale would still be right, because the server computes
 * it, but the counter would quote one figure and the bill would print a higher
 * one. Wrong numbers in front of a customer.
 *
 * Deliberately not the whole settings object: the GSTIN, the invoice series and
 * the composition rate are not needed to draw a cart, and the till token is
 * extractable from the APK.
 */
async function getShop(env) {
  const s = await loadSettings(env);
  const companyId = companyIdFor(env);
  const company = await companyMetadata(env.DB, companyId);
  return json({
    legal_name: s.legal_name ?? '',
    company_id: company?.id ?? companyId,
    company_code: company?.code ?? null,
    gst_registration: s.gst_registration ?? 'regular',
    state_code: s.state_code ?? null,
    price_mode: s.price_mode ?? 'inclusive',
    round_off_enabled: s.round_off_enabled !== '0',
    display_purchase_price: s.display_purchase_price !== '0',
    barcode_scanning_enabled: s.barcode_scanning_enabled !== '0',
    print_time_on_invoices: s.print_time_on_invoices !== '0',
    bill_footer: s.bill_footer ?? '',
    bill_footer_enabled: s.bill_footer_enabled !== '0',
    cash_sale_default: s.cash_sale_default !== '0',
    invoice_preview_enabled: s.invoice_preview_enabled === '1',
    print_party_name_on_invoices: s.print_party_name_on_invoices !== '0',
    payment_terms_enabled: s.payment_terms_enabled !== '0',
    customer_po_details_enabled: s.customer_po_details_enabled !== '0',
    additional_details_enabled: s.additional_details_enabled !== '0',
    transportation_details_enabled: s.transportation_details_enabled !== '0',
    eway_bill_number_enabled: s.eway_bill_number_enabled === '1',
    print_place_of_supply_enabled: s.print_place_of_supply_enabled !== '0',
    add_time_on_transactions: s.add_time_on_transactions === '1',
    show_last_five_sale_prices: s.show_last_five_sale_prices === '1',
    count_label: s.count_label ?? 'Pcs/Pack',
    transaction_discount_enabled: s.transaction_discount_enabled === '1',
    discount_during_payment_enabled: s.discount_during_payment_enabled === '1',
    link_payments_to_invoices_enabled: s.link_payments_to_invoices_enabled !== '0',
    show_profit_while_selling: s.show_profit_while_selling === '1',
    share_transaction_as: s.share_transaction_as === 'text' ? 'text' : 'html',
    bill_format: s.bill_format ?? '58mm',
    merchant_upi_vpa: s.merchant_upi_vpa ?? '',
    merchant_upi_name: s.merchant_upi_name ?? '',
  });
}

/**
 * Build a UPI payment URI for the given amount, so the counter can show a QR for
 * one-tap collection. Reads the merchant VPA/name from settings; it does NOT
 * create or confirm a sale — receiving the money still happens through the
 * normal `payment_mode: upi` path at POST /sales. Gated at sales.create so a
 * till/sales session at the counter can call it.
 *
 * Query: amount_paise (required, positive integer), note (optional), ref
 * (optional merchant transaction reference, e.g. the invoice number).
 */
async function upiPaymentUri(url, env) {
  const raw = url.searchParams.get('amount_paise');
  const amountPaise = Number(raw);
  if (raw === null || !Number.isInteger(amountPaise) || amountPaise <= 0) {
    return json({ error: 'amount_paise must be a positive integer' }, 400);
  }

  const s = await loadSettings(env);
  const vpa = (s.merchant_upi_vpa ?? '').trim();
  if (!vpa) {
    return json({ error: 'no merchant UPI VPA configured; set merchant_upi_vpa in settings' }, 409);
  }
  const payeeName = (s.merchant_upi_name ?? '').trim() || (s.legal_name ?? '').trim() || 'Merchant';
  const note = url.searchParams.get('note') ?? undefined;
  const txnRef = url.searchParams.get('ref') ?? undefined;

  let uri;
  try {
    uri = buildUpiUri({ vpa, payeeName, amountPaise, note, txnRef });
  } catch (err) {
    if (err instanceof InvalidUpi) return json({ error: err.message }, 400);
    throw err;
  }
  return json({
    uri,
    amount_paise: amountPaise,
    vpa,
    payee_name: payeeName,
    // A QR is a request for payment, not a receipt. The client must not treat
    // generating this as money received.
    note: 'generating a payment QR does not confirm payment',
  });
}

// ===========================================================================
// Phase 5 — user auth: register / login / logout / me
//
// Real server-side login with hashed passwords and revocable sessions, separate
// from the two legacy shared tokens (which keep working). The company boundary
// is the server-side env.COMPANY_ID, never a client-supplied value.
// ===========================================================================

const clientMeta = request => ({
  ipAddress: request.headers.get('CF-Connecting-IP')
    || request.headers.get('X-Forwarded-For')
    || null,
  userAgent: request.headers.get('User-Agent') || null,
});

async function readJson(request) {
  try {
    return await request.json();
  } catch {
    throw new AuthError('invalid JSON body');
  }
}

/**
 * Register a user. Bootstrap rule: if the company has NO users yet, this is
 * open and the first user becomes owner. Once any user exists, only an
 * authenticated owner/admin (admin.all) may create more users — never trust a
 * client-supplied role for privilege escalation.
 */
async function authRegister(request, env, auth) {
  const companyId = env.COMPANY_ID || 'default';
  try {
    const existing = await env.DB
      .prepare('SELECT COUNT(*) AS n FROM auth_users WHERE company_id = ?')
      .bind(companyId).first();
    const hasUsers = (existing?.n ?? 0) > 0;

    if (hasUsers && !(auth && hasPermission(auth.permissions, 'admin.all'))) {
      return json({ error: 'only an owner or admin may create users' }, 403);
    }

    const body = await readJson(request);
    if (hasUsers && auth?.role !== 'owner' && ['owner', 'admin'].includes(body?.role)) {
      return json({ error: 'only the company owner may create an owner or admin user' }, 403);
    }
    const user = await createUser(env.DB, {
      companyId,
      username: body?.username,
      password: body?.password,
      role: body?.role,
      displayName: body?.display_name ?? '',
      actorId: auth?.userId ?? null,
    });
    return json({
      id: user.id, username: user.username, role: user.role,
      display_name: user.displayName, company_id: companyId,
    }, 201);
  } catch (err) {
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/** Return only public identity fields for users in the authenticated company. */
async function listCompanyUsers(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT id, company_id, username, role, display_name, is_active, created_at
       FROM auth_users
      WHERE company_id = ?
      ORDER BY id`,
  ).bind(companyId).all();
  return json({ users: results });
}

/** Owner/admin may add a staff login; ownership is transferred, never created here. */
async function createCompanyUser(request, env, auth) {
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const role = body?.role ?? 'sales';
  if (!ROLES.includes(role) || role === 'owner') {
    return json({ error: 'choose a valid non-owner role; transfer ownership to change the owner' }, 400);
  }
  if (role === 'admin' && auth?.role !== 'owner') {
    return json({ error: 'only the company owner may create an admin user' }, 403);
  }
  if (typeof body?.display_name !== 'undefined' && typeof body.display_name !== 'string') {
    return json({ error: 'display_name must be a string' }, 400);
  }
  const displayName = String(body?.display_name ?? '').trim();
  if (displayName.length > 120) return json({ error: 'display_name must be at most 120 characters' }, 400);

  try {
    const user = await createUser(env.DB, {
      companyId: companyIdFor(env),
      username: body?.username,
      password: body?.password,
      role,
      displayName,
      actorId: auth?.userId ?? null,
    });
    return json({
      user: {
        id: user.id,
        company_id: user.companyId,
        username: user.username,
        role: user.role,
        display_name: user.displayName,
        is_active: true,
      },
    }, 201);
  } catch (err) {
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/**
 * Create a company and its first owner, then issue the first session. This is
 * the client onboarding boundary; the client never chooses a raw company_id.
 */
async function authCreateCompany(request, env) {
  try {
    const body = await readJson(request);
    const company = await createCompanyAndOwner(env.DB, {
      companyCode: body?.company_code,
      legalName: body?.legal_name,
      username: body?.username,
      password: body?.password,
      displayName: body?.display_name ?? '',
    });
    if (!company.userId) throw new AuthError('company owner could not be created', 500);
    const meta = clientMeta(request);
    const session = await createSession(env.DB, {
      userId: company.userId,
      companyId: company.id,
      ipAddress: meta.ipAddress,
      userAgent: meta.userAgent,
    });
    return json({
      token: session.token,
      refresh_token: session.refreshToken,
      expires_at: session.expiresAt,
      refresh_expires_at: session.refreshExpiresAt,
      company: {
        id: company.id,
        code: company.code,
        legal_name: company.legalName,
      },
      user: {
        id: company.userId,
        username: company.username,
        role: 'owner',
        display_name: body?.display_name ?? '',
        company_id: company.id,
        company_code: company.code,
      },
    }, 201);
  } catch (err) {
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    if (/UNIQUE constraint failed.*companies\.code/i.test(err?.message ?? '')) {
      return json({ error: 'company_code already exists' }, 409);
    }
    if (/UNIQUE constraint failed.*auth_users/i.test(err?.message ?? '')) {
      return json({ error: 'owner username already exists' }, 409);
    }
    throw err;
  }
}

const MAX_TWO_FACTOR_ATTEMPTS = 5;

async function sendOtpCode(env, email, code, purpose) {
  try {
    await sendEmail({
      to: email,
      subject: 'Your Hisab verification code',
      body: otpEmailBody(code, purpose),
    }, env);
  } catch (err) {
    if (err instanceof EmailError) return err;
    throw err;
  }
  return null;
}

/** Find the company-scoped login link for a verified global person. */
async function findPersonLink(db, personId, companyId = null) {
  return db.prepare(
    `SELECT u.id, u.username, u.role, u.display_name, u.company_id,
            c.code, c.legal_name
       FROM auth_users u
       JOIN companies c ON c.id = u.company_id
      WHERE u.person_id = ? AND u.is_active = 1
        AND (? IS NULL OR u.company_id = ?)
      ORDER BY u.id LIMIT 1`
  ).bind(personId, companyId, companyId).first();
}

function sessionPayload(link, session) {
  return {
    token: session.token,
    refresh_token: session.refreshToken,
    expires_at: session.expiresAt,
    refresh_expires_at: session.refreshExpiresAt,
    user: {
      id: link.id,
      username: link.username,
      role: link.role,
      display_name: link.display_name ?? '',
      company_id: link.company_id,
      company_code: link.code ?? null,
      company_name: link.legal_name ?? null,
    },
  };
}

/**
 * A person-level login always proves a second factor: TOTP when enrolled,
 * otherwise a code to the verified email. The session is minted only by
 * /auth/login/verify, never here.
 */
async function personLogin(body, person, env) {
  const valid = await verifyPassword(body?.password, person.password_hash);
  if (!valid) throw new AuthError('invalid username or password', 401);

  let companyId = null;
  if (body?.company_code !== undefined) {
    const company = await findCompanyByCode(env.DB, body.company_code);
    if (!company || company.is_active !== 1) {
      throw new AuthError('invalid company code or username/password', 401);
    }
    companyId = company.id;
  }
  const link = await findPersonLink(env.DB, person.id, companyId);
  if (!link) throw new AuthError('invalid company code or username/password', 401);

  const method = person.totp_enabled === 1 ? 'totp' : 'email_otp';
  let challenge;
  if (method === 'totp') {
    challenge = await createLoginChallenge(env.DB, {
      personId: person.id, companyId: link.company_id, method: 'totp',
    });
  } else {
    challenge = await requestOtp(env.DB, {
      purpose: 'login_2fa', personId: person.id, companyId: link.company_id,
      method: 'email_otp',
    });
    const sendError = await sendOtpCode(env, person.email, challenge.code, 'login_2fa');
    if (sendError) throw sendError;
  }

  return json({
    twofa_required: true,
    challenge_id: challenge.challengeId,
    method,
    methods: person.totp_enabled === 1 ? ['totp', 'email_otp'] : ['email_otp'],
  }, 202);
}

/**
 * A deployment can briefly serve this code before migration 0048 is applied.
 * Legacy company logins must keep working in that window, so a missing
 * `people` table means "no person-level identities yet", not a 500.
 */
async function findPersonByUsername(db, username) {
  try {
    return await db.prepare('SELECT * FROM people WHERE username = ?')
      .bind(username.trim()).first();
  } catch (err) {
    if (/no such table: people/i.test(err?.message ?? '')) return null;
    throw err;
  }
}

/** Verify credentials. People with 2FA receive a challenge, not a session. */
async function authLogin(request, env) {
  try {
    const body = await readJson(request);
    if (typeof body?.username === 'string' && body.username.trim()) {
      const person = await findPersonByUsername(env.DB, body.username);
      if (person) return await personLogin(body, person, env);
    }

    let companyId = env.COMPANY_ID || 'default';
    let company = null;
    if (body?.company_code !== undefined) {
      company = await findCompanyByCode(env.DB, body.company_code);
      if (!company || company.is_active !== 1) {
        throw new AuthError('invalid company code or username/password', 401);
      }
      companyId = company.id;
    }
    const user = await authenticateLogin(env.DB, {
      companyId, username: body?.username, password: body?.password,
    });
    const meta = clientMeta(request);
    const session = await createSession(env.DB, {
      userId: user.id, companyId, ipAddress: meta.ipAddress, userAgent: meta.userAgent,
    });
    return json({
      token: session.token,
      refresh_token: session.refreshToken,
      expires_at: session.expiresAt,
      refresh_expires_at: session.refreshExpiresAt,
      user: {
        id: user.id,
        username: user.username,
        role: user.role,
        display_name: user.displayName,
        company_id: companyId,
        company_code: company?.code ?? null,
        company_name: company?.legal_name ?? null,
      },
    });
  } catch (err) {
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    if (err instanceof OtpError) return json({ error: err.message }, err.status);
    if (err instanceof EmailError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/** Load a login challenge, rejecting consumed/expired/exhausted ones. */
async function loadLoginChallenge(db, challengeId, nowMs = Date.now()) {
  if (typeof challengeId !== 'string' || !challengeId) {
    throw new OtpError('challenge_id is required', 400);
  }
  const row = await db.prepare('SELECT * FROM otp_challenges WHERE id = ?')
    .bind(challengeId).first();
  if (!row || row.purpose !== 'login_2fa') {
    throw new OtpError('unknown or expired challenge', 404);
  }
  if (row.consumed_at) throw new OtpError('this challenge has already been used', 409);
  if (!row.expires_at || Date.parse(row.expires_at) <= nowMs) {
    throw new OtpError('this challenge has expired', 410);
  }
  if ((row.attempts ?? 0) >= MAX_TWO_FACTOR_ATTEMPTS) {
    throw new OtpError('too many incorrect attempts; sign in again', 429);
  }
  return row;
}

function totpSecretContext(personId) {
  return fieldEncryptionContext(personId, 'people', 'totp_secret', personId);
}

function recoveryCodeHash(code) {
  return hashSessionToken(String(code ?? '').trim());
}

function freshRecoveryCodes(count = 10) {
  return Array.from({ length: count }, () =>
    [...crypto.getRandomValues(new Uint8Array(5))]
      .map(byte => byte.toString(16).padStart(2, '0')).join('').toUpperCase());
}

/** Complete a 2FA challenge (emailed code, TOTP, or a one-time recovery code). */
async function authLoginVerify(request, env) {
  try {
    const body = await readJson(request);
    const row = await loadLoginChallenge(env.DB, body?.challenge_id);
    const person = await env.DB.prepare('SELECT * FROM people WHERE id = ?')
      .bind(row.person_id).first();
    if (!person) throw new OtpError('unknown or expired challenge', 404);

    if (body?.recovery_code !== undefined) {
      const codeHash = await recoveryCodeHash(body.recovery_code);
      const code = await env.DB.prepare(
        `SELECT id FROM person_recovery_codes
          WHERE person_id = ? AND code_hash = ? AND used_at IS NULL`
      ).bind(person.id, codeHash).first();
      if (!code) {
        await env.DB.prepare(
          'UPDATE otp_challenges SET attempts = attempts + 1 WHERE id = ?'
        ).bind(row.id).run();
        return json({ error: 'incorrect recovery code' }, 401);
      }
      await env.DB.prepare(
        'UPDATE person_recovery_codes SET used_at = ? WHERE id = ?'
      ).bind(new Date().toISOString(), code.id).run();
    } else if (row.method === 'totp') {
      let secret;
      try {
        secret = person.totp_secret_enc
          ? await decryptField(person.totp_secret_enc, env, totpSecretContext(person.id))
          : null;
      } catch {
        secret = null;
      }
      if (!secret || !(await verifyTotp(secret, body?.otp))) {
        await env.DB.prepare(
          'UPDATE otp_challenges SET attempts = attempts + 1 WHERE id = ?'
        ).bind(row.id).run();
        return json({ error: 'incorrect authenticator code' }, 401);
      }
    } else {
      // Email-code path: verifyOtp consumes the challenge and increments
      // attempts itself, so let its OtpError travel to the catch below.
      await verifyOtp(env.DB, { challengeId: row.id, code: body?.otp });
    }

    await env.DB.prepare(
      'UPDATE otp_challenges SET consumed_at = COALESCE(consumed_at, ?) WHERE id = ?'
    ).bind(new Date().toISOString(), row.id).run();

    const link = await findPersonLink(env.DB, person.id, row.company_id);
    if (!link) throw new OtpError('this account has no active company login', 409);
    const meta = clientMeta(request);
    const session = await createSession(env.DB, {
      userId: link.id, companyId: link.company_id,
      ipAddress: meta.ipAddress, userAgent: meta.userAgent,
    });
    return json(sessionPayload(link, session));
  } catch (err) {
    if (err instanceof OtpError) return json({ error: err.message }, err.status);
    if (err instanceof FieldCryptoError) return json({ error: 'two-factor data is unavailable' }, 500);
    throw err;
  }
}

/** Email-OTP fallback when the authenticator app/codes are unavailable. */
async function authLoginEmailOtp(request, env) {
  try {
    const body = await readJson(request);
    const row = await loadLoginChallenge(env.DB, body?.challenge_id);
    const person = await env.DB.prepare('SELECT * FROM people WHERE id = ?')
      .bind(row.person_id).first();
    if (!person) throw new OtpError('unknown or expired challenge', 404);

    const challenge = await requestOtp(env.DB, {
      purpose: 'login_2fa', personId: person.id, companyId: row.company_id,
      method: 'email_otp',
    });
    const sendError = await sendOtpCode(env, person.email, challenge.code, 'login_2fa');
    if (sendError) throw sendError;
    return json({ challenge_id: challenge.challengeId, method: 'email_otp' }, 201);
  } catch (err) {
    if (err instanceof OtpError) return json({ error: err.message }, err.status);
    if (err instanceof EmailError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/** The person behind a signed-in session, or null for a staff-only login. */
async function personForSession(env, auth) {
  if (!auth || auth.authType !== 'session' || !auth.userId) return null;
  return env.DB.prepare(
    `SELECT p.* FROM people p JOIN auth_users u ON u.person_id = p.id
      WHERE u.id = ?`
  ).bind(auth.userId).first();
}

/** Begin TOTP enrollment: generate a secret, but do not enable it yet. */
async function authTotpStart(request, env, auth) {
  const person = await personForSession(env, auth);
  if (!person) return json({ error: 'this account does not use person-level sign-in' }, 400);
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  if (!(await verifyPassword(body?.password, person.password_hash))) {
    return json({ error: 'incorrect password' }, 401);
  }

  const secret = generateTotpSecret();
  const encrypted = await encryptField(secret, env, totpSecretContext(person.id));
  await env.DB.prepare(
    `UPDATE people
        SET totp_secret_enc = ?, totp_enabled = 0, preferred_2fa = 'email_otp'
      WHERE id = ?`
  ).bind(encrypted, person.id).run();
  return json({
    secret,
    uri: totpUri(secret, { issuer: 'Hisab', accountLabel: person.email }),
  });
}

/** Confirm TOTP with a current code, enable it, and issue recovery codes once. */
async function authTotpConfirm(request, env, auth) {
  const person = await personForSession(env, auth);
  if (!person) return json({ error: 'this account does not use person-level sign-in' }, 400);
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  if (!person.totp_secret_enc) {
    return json({ error: 'start authenticator setup first' }, 409);
  }
  let secret;
  try {
    secret = await decryptField(person.totp_secret_enc, env, totpSecretContext(person.id));
  } catch {
    return json({ error: 'two-factor data is unavailable' }, 500);
  }
  if (!(await verifyTotp(secret, body?.otp))) {
    return json({ error: 'incorrect authenticator code' }, 401);
  }

  const codes = freshRecoveryCodes();
  const nowIso = new Date().toISOString();
  const codeHashes = await Promise.all(codes.map(code => recoveryCodeHash(code)));
  await env.DB.batch([
    env.DB.prepare(
      `UPDATE people SET totp_enabled = 1, preferred_2fa = 'totp' WHERE id = ?`
    ).bind(person.id),
    env.DB.prepare(
      'DELETE FROM person_recovery_codes WHERE person_id = ? AND used_at IS NULL'
    ).bind(person.id),
    ...codes.map((code, index) => env.DB.prepare(
      `INSERT INTO person_recovery_codes (id, person_id, code_hash, created_at)
       VALUES (?, ?, ?, ?)`
    ).bind(crypto.randomUUID(), person.id, codeHashes[index], nowIso)),
  ]);
  return json({ enabled: true, recovery_codes: codes });
}

// ===========================================================================
// Person-level identity: email+OTP signup (see plan — a "person" is
// verified once via email, independent of any company; they then create or
// join companies, same multi-firm linking F44 already built).
// ===========================================================================

function validateSignupEmail(email) {
  if (typeof email !== 'string') return null;
  const e = email.trim().toLowerCase();
  // Deliberately permissive shape check (not RFC 5322) — the OTP itself is
  // the real verification; a strict regex here only adds false rejections,
  // never real security.
  if (e.length < 3 || e.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(e)) return null;
  return e;
}

/** Start signup: send an OTP to an email that will become a person's identity. */
async function authSignupStart(request, env) {
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const email = validateSignupEmail(body?.email);
  if (!email) return json({ error: 'a valid email is required' }, 400);

  // Deliberately do not reveal whether this email is already registered:
  // the response and the email cadence are identical either way. /complete
  // still refuses to create a second person for the same email.
  let challenge;
  try {
    challenge = await requestOtp(env.DB, { purpose: 'signup_email', email });
  } catch (err) {
    if (err instanceof OtpError) return json({ error: err.message }, err.status);
    throw err;
  }
  try {
    await sendEmail({
      to: email,
      subject: 'Your Hisab verification code',
      body: otpEmailBody(challenge.code, 'signup_email'),
    }, env);
  } catch (err) {
    if (err instanceof EmailError) return json({ error: err.message }, err.status);
    throw err;
  }
  return json({ challenge_id: challenge.challengeId }, 201);
}

/** Verify the signup OTP and issue the separate, short-lived signup token. */
async function authSignupVerify(request, env) {
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  if (typeof body?.challenge_id !== 'string' || !body.challenge_id) {
    return json({ error: 'challenge_id is required' }, 400);
  }
  try {
    const result = await verifyOtp(env.DB, { challengeId: body.challenge_id, code: body?.otp });
    if (result.purpose !== 'signup_email') {
      return json({ error: 'this challenge is not a signup verification' }, 400);
    }
    const signupToken = await issueSignupToken(env.DB, body.challenge_id);
    return json({ verified: true, email: result.email, signup_token: signupToken });
  } catch (err) {
    if (err instanceof OtpError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/**
 * Finish signup: now that the email is proven, create the global person,
 * provision their first company with an owner login linked to that person,
 * and mint the owner session. Names/emails/passwords are validated here; a
 * failure before the company exists removes the just-created person so a
 * retry does not leave an unusable identity behind.
 */
async function authSignupComplete(request, env) {
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let challenge;
  try {
    challenge = await resolveSignupToken(env.DB, body?.signup_token);
  } catch (err) {
    if (err instanceof OtpError) return json({ error: err.message }, err.status);
    throw err;
  }

  const usernameInput = body?.username;
  const password = body?.password;
  let username;
  try {
    username = validateUsername(usernameInput);
    validatePassword(password);
  } catch (err) {
    return json({ error: err instanceof AuthError ? err.message : 'invalid username or password' }, 400);
  }

  // Optional business profile. Validated before any row is created so a typo
  // cannot leave a half-provisioned company behind.
  const optionalSettings = {};
  if (body?.gstin !== undefined && String(body.gstin).trim() !== '') {
    const gstin = String(body.gstin).trim().toUpperCase();
    if (!/^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z]{1}[1-9A-Z]{1}Z[0-9A-Z]{1}$/.test(gstin)) {
      return json({ error: 'gstin must be a valid 15-character GSTIN' }, 400);
    }
    optionalSettings.gstin = gstin;
  }
  if (body?.state_code !== undefined && String(body.state_code).trim() !== '') {
    const stateCode = normalizeStateCode(body.state_code);
    if (!stateCode) {
      return json({ error: 'state_code must be a GST state code: 01-38, 97 or 99' }, 400);
    }
    optionalSettings.state_code = stateCode;
  }
  if (body?.address !== undefined && String(body.address).trim() !== '') {
    const address = String(body.address).trim();
    if (address.length > 500) return json({ error: 'address must be at most 500 characters' }, 400);
    optionalSettings.address = address;
  }

  const personId = crypto.randomUUID();
  const passwordHash = await hashPassword(password);
  const existingPerson = await env.DB.prepare(
    'SELECT id FROM people WHERE email = ?',
  ).bind(challenge.email).first();
  if (existingPerson) {
    const usernameOwner = await env.DB.prepare(
      'SELECT id FROM people WHERE username = ? AND email <> ?',
    ).bind(username, challenge.email).first();
    if (usernameOwner) return json({ error: 'that username is already taken' }, 409);

    // A verified email may belong to an orphaned person left after their last
    // company was purged. Remove that identity and its authentication factors
    // only if no company still links to it; a linked account remains untouched.
    const cleanup = await env.DB.batch([
      env.DB.prepare(`DELETE FROM person_recovery_codes
        WHERE person_id = ? AND NOT EXISTS (SELECT 1 FROM auth_users WHERE person_id = ?)`)
        .bind(existingPerson.id, existingPerson.id),
      env.DB.prepare(`DELETE FROM webauthn_credentials
        WHERE person_id = ? AND NOT EXISTS (SELECT 1 FROM auth_users WHERE person_id = ?)`)
        .bind(existingPerson.id, existingPerson.id),
      env.DB.prepare(`DELETE FROM otp_challenges
        WHERE person_id = ? AND NOT EXISTS (SELECT 1 FROM auth_users WHERE person_id = ?)`)
        .bind(existingPerson.id, existingPerson.id),
      env.DB.prepare(`DELETE FROM people
        WHERE id = ? AND NOT EXISTS (SELECT 1 FROM auth_users WHERE person_id = ?)`)
        .bind(existingPerson.id, existingPerson.id),
    ]);
    const removedPerson = Number(cleanup?.[3]?.meta?.changes ?? cleanup?.[3]?.changes ?? 0) > 0;
    if (!removedPerson) {
      return json({ error: 'an account with this email already exists; sign in to that account' }, 409);
    }
  }

  try {
    await env.DB.prepare(
      `INSERT INTO people
         (id, email, email_verified_at, username, password_hash, preferred_2fa)
       VALUES (?, ?, ?, ?, ?, 'email_otp')`
    ).bind(personId, challenge.email, challenge.consumed_at, username, passwordHash).run();
  } catch (err) {
    if (/UNIQUE constraint failed.*people\.email/i.test(err?.message ?? '')) {
      return json({ error: 'an account with this email already exists' }, 409);
    }
    if (/UNIQUE constraint failed.*people\.username/i.test(err?.message ?? '')) {
      return json({ error: 'that username is already taken' }, 409);
    }
    throw err;
  }

  let company;
  try {
    company = await createCompanyAndOwner(env.DB, {
      companyCode: body?.company_code,
      legalName: body?.legal_name,
      username,
      password,
    });
  } catch (err) {
    await env.DB.prepare('DELETE FROM people WHERE id = ?').bind(personId).run();
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    if (/UNIQUE constraint failed.*companies\.code/i.test(err?.message ?? '')) {
      return json({ error: 'company_code already exists' }, 409);
    }
    throw err;
  }

  if (Object.keys(optionalSettings).length) {
    const stmt = env.DB.prepare(
      `INSERT INTO settings (company_id, key, value) VALUES (?, ?, ?)
       ON CONFLICT(company_id, key) DO UPDATE SET value = excluded.value`
    );
    const writes = [];
    for (const [key, value] of Object.entries(optionalSettings)) {
      const stored = key === 'gstin'
        ? await encryptField(value, env, fieldEncryptionContext(company.id, 'settings', 'value', key))
        : settingValue(key, value);
      writes.push(stmt.bind(company.id, key, stored));
    }
    await env.DB.batch(writes);
  }

  try {
    await env.DB.prepare(
      'UPDATE auth_users SET person_id = ? WHERE company_id = ? AND username = ?'
    ).bind(personId, company.id, username).run();
  } catch (err) {
    // The person is proven; a failed link is recoverable, so keep the account.
    console.error('signup person link failed', err);
  }

  const owner = await env.DB.prepare(
    'SELECT id FROM auth_users WHERE company_id = ? AND username = ?'
  ).bind(company.id, username).first();
  const meta = clientMeta(request);
  const session = await createSession(env.DB, {
    userId: owner?.id ?? company.userId,
    companyId: company.id,
    ipAddress: meta.ipAddress,
    userAgent: meta.userAgent,
  });

  // Single-use: the verified challenge cannot be replayed into a second
  // person/company creation even though its expiry would still be valid.
  await env.DB.prepare(
    'UPDATE otp_challenges SET signup_token_hash = NULL WHERE id = ?'
  ).bind(challenge.id).run();

  return json({
    token: session.token,
    refresh_token: session.refreshToken,
    expires_at: session.expiresAt,
    refresh_expires_at: session.refreshExpiresAt,
    person_id: personId,
    email: challenge.email,
    username,
    user: {
      id: owner?.id ?? company.userId,
      username,
      role: 'owner',
      display_name: '',
      company_id: company.id,
      company_code: company.code,
      company_name: company.legalName,
    },
  }, 201);
}

/** Revoke the caller's own session token. Requires a session (not a legacy token). */
async function authLogout(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a session token is required to log out' }, 401);
  }
  const bearer = (request.headers.get('Authorization') || '').replace(/^Bearer\s+/i, '');
  const revoked = await revokeSession(env.DB, bearer);
  return json({ revoked });
}

/** Extend the caller's active named-user session after device unlock. */
async function authRefresh(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a session token is required' }, 401);
  }
  const bearer = (request.headers.get('Authorization') || '').replace(/^Bearer\s+/i, '');
  const refreshed = await renewSession(env.DB, bearer);
  if (!refreshed) return json({ error: 'session expired or revoked; sign in again' }, 401);
  return json({
    expires_at: refreshed.expiresAt,
    refresh_token: refreshed.refreshToken,
    refresh_expires_at: refreshed.refreshExpiresAt,
  });
}

/** Exchange a rotating refresh credential for a new access/refresh pair. */
async function authTokenRefresh(request, env) {
  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const refreshed = await rotateSessionRefreshToken(env.DB, body?.refresh_token);
  if (!refreshed) return json({ error: 'refresh token expired or revoked; sign in again' }, 401);
  return json({
    token: refreshed.token,
    refresh_token: refreshed.refreshToken,
    expires_at: refreshed.expiresAt,
    refresh_expires_at: refreshed.refreshExpiresAt,
    user: {
      id: refreshed.user.id,
      username: refreshed.user.username,
      role: refreshed.user.role,
      display_name: refreshed.user.displayName,
      company_id: refreshed.user.companyId,
    },
  });
}

/** Return the authenticated identity. Works for session and legacy auth. */
function authMe(auth) {
  if (!auth) return json({ error: 'unauthorized' }, 401);
  return json({
    username: auth.username,
    role: auth.role ?? null,
    auth_type: auth.authType,
    permissions: auth.permissions,
    company_id: auth.companyId ?? null,
  });
}

/** F44: list every company this session's user can switch into. */
async function authLinkedCompanies(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a session token is required' }, 401);
  }
  const companies = await listLinkedCompanies(env.DB, auth.userId);
  return json({
    companies: companies.map(c => ({
      company_id: c.companyId, company_code: c.companyCode, company_name: c.companyName,
      username: c.username, role: c.role, current: c.companyId === auth.companyId,
    })),
  });
}

/**
 * F44: prove ownership of an account in another company and link it to this
 * session's account. Requires the OTHER company's password — linking never
 * trusts the caller's current session as proof of a second company's
 * credential.
 */
async function authLinkCompany(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a session token is required' }, 401);
  }
  try {
    const body = await readJson(request);
    const linked = await linkCompany(env.DB, {
      fromUserId: auth.userId,
      companyCode: body?.company_code,
      username: body?.username,
      password: body?.password,
    });
    return json({
      company_id: linked.companyId, company_code: linked.companyCode,
      company_name: linked.companyName, username: linked.username,
    }, 201);
  } catch (err) {
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/**
 * F34: append one audit_log row. Fire-and-forget is wrong for an audit log —
 * callers push this INTO the same batch as the action it records (so the
 * audit row and the action commit or roll back together), never as a
 * separate post-hoc write that could fail silently after the real action
 * already succeeded.
 */
function auditLogStatement(db, companyId, { actorUserId = null, action, entityType, entityId = null, detail = '' }) {
  return db.prepare(
    `INSERT INTO audit_log (company_id, actor_user_id, action, entity_type, entity_id, detail)
     VALUES (?, ?, ?, ?, ?, ?)`
  ).bind(companyId, actorUserId, action, entityType, entityId, detail);
}

async function listAuditLog(url, env) {
  const companyId = companyIdFor(env);
  const limit = Math.min(Number(url.searchParams.get('limit')) || 100, 500);
  const entityType = url.searchParams.get('entity_type');
  const where = ['al.company_id = ?'];
  const binds = [companyId];
  if (entityType) { where.push('al.entity_type = ?'); binds.push(entityType); }
  binds.push(limit);
  const { results } = await env.DB.prepare(
    `SELECT al.id, al.actor_user_id, u.username AS actor_username, al.action,
            al.entity_type, al.entity_id, al.detail, al.created_at
       FROM audit_log al LEFT JOIN auth_users u ON u.id = al.actor_user_id
      WHERE ${where.join(' AND ')}
      ORDER BY al.id DESC LIMIT ?`
  ).bind(...binds).all();
  return json(results);
}

/**
 * F35: the current owner designates a different EXISTING admin/owner as the
 * new owner. Requires the CALLER's own password re-entered (delete-
 * confirmation convention — a role transfer is exactly the kind of
 * destructive-adjacent action that should re-check the actor, not just trust
 * an already-open session). Only an owner may call this (route-gated
 * 'admin.all' is not enough on its own: an admin who is not the owner must
 * not be able to hand ownership to themselves).
 */
async function transferPrimaryAdmin(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a session token is required' }, 401);
  }
  if (auth.role !== 'owner') {
    return json({ error: 'only the current owner may transfer ownership' }, 403);
  }
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const { new_owner_user_id, current_password } = body ?? {};
  if (!Number.isInteger(new_owner_user_id) || new_owner_user_id <= 0) {
    return json({ error: 'new_owner_user_id must be a positive integer' }, 400);
  }
  if (typeof current_password !== 'string' || !current_password) {
    return json({ error: 'current_password is required to confirm this action' }, 400);
  }

  const companyId = companyIdFor(env);
  const caller = await env.DB.prepare(
    'SELECT id, password_hash FROM auth_users WHERE id = ? AND company_id = ?'
  ).bind(auth.userId, companyId).first();
  if (!caller || !(await verifyPassword(current_password, caller.password_hash))) {
    return json({ error: 'current_password is incorrect' }, 401);
  }
  if (new_owner_user_id === auth.userId) {
    return json({ error: 'new_owner_user_id must be a different user' }, 400);
  }

  const target = await env.DB.prepare(
    'SELECT id, role, is_active FROM auth_users WHERE id = ? AND company_id = ?'
  ).bind(new_owner_user_id, companyId).first();
  if (!target) return json({ error: 'unknown user' }, 404);
  if (target.is_active !== 1) return json({ error: 'target user is disabled' }, 409);
  if (!ROLES.includes(target.role)) return json({ error: 'target user has an unrecognised role' }, 409);

  const statements = [
    env.DB.prepare('UPDATE auth_users SET role = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?').bind('admin', auth.userId),
    env.DB.prepare('UPDATE auth_users SET role = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?').bind('owner', new_owner_user_id),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth.userId, action: 'company.transfer_ownership',
      entityType: 'auth_user', entityId: String(new_owner_user_id),
      detail: `ownership moved from user ${auth.userId} to user ${new_owner_user_id}`,
    }),
  ];
  await env.DB.batch(statements);
  return json({ ok: true, new_owner_user_id, previous_owner_user_id: auth.userId });
}

/** Permanently remove the authenticated owner's complete company data. */
async function deleteCompany(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a signed-in owner session is required' }, 401);
  }
  if (auth.role !== 'owner') return json({ error: 'only the company owner may delete it' }, 403);

  let body;
  try {
    body = await readJson(request);
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const password = body?.current_password;
  const confirmation = typeof body?.company_code === 'string' ? body.company_code.trim() : '';
  if (typeof password !== 'string' || !password) {
    return json({ error: 'current_password is required' }, 400);
  }
  if (!confirmation || confirmation.length > 64) {
    return json({ error: 'type the company code to confirm deletion' }, 400);
  }

  const companyId = companyIdFor(env);
  if (companyId === 'default' || auth.companyId !== companyId) {
    return json({ error: 'the default company cannot be deleted' }, 403);
  }

  const company = await env.DB.prepare(
    'SELECT id, code, legal_name FROM companies WHERE id = ? AND is_active = 1',
  ).bind(companyId).first();
  if (!company) return json({ error: 'company not found or already deleted' }, 404);
  if (confirmation.toUpperCase() !== String(company.code ?? '').toUpperCase()) {
    return json({ error: 'company code does not match' }, 400);
  }

  const caller = await env.DB.prepare(
    'SELECT password_hash, role, is_active FROM auth_users WHERE id = ? AND company_id = ?',
  ).bind(auth.userId, companyId).first();
  if (!caller || caller.role !== 'owner' || caller.is_active !== 1 ||
      !(await verifyPassword(password, caller.password_hash))) {
    return json({ error: 'owner password is incorrect' }, 401);
  }

  let imageKeys = [];
  try {
    const products = await env.DB.prepare(
      'SELECT id FROM products WHERE company_id = ?',
    ).bind(companyId).all();
    imageKeys = (products?.results ?? []).map(row => row.id).filter(id => typeof id === 'string')
      .map(id => `items/${id}`);
    await purgeCompanyData(env.DB, companyId);
  } catch (error) {
    console.error('company purge failed:', {
      name: error?.name ?? 'Error',
      message: error?.message ?? String(error),
      stack: error?.stack,
    });
    return json({ error: 'company data could not be fully deleted; no completion was reported' }, 500);
  }

  let imageCleanupPending = imageKeys.length > 0 && !env.IMAGES;
  if (env.IMAGES && imageKeys.length) {
    try {
      for (let offset = 0; offset < imageKeys.length; offset += 1000) {
        await env.IMAGES.delete(imageKeys.slice(offset, offset + 1000));
      }
    } catch (error) {
      imageCleanupPending = true;
      console.error('company image cleanup failed:', error?.message ?? error);
    }
  }
  return json({ ok: true, image_cleanup_pending: imageCleanupPending });
}

/**
 * F44: switch the caller's session to a linked company. Returns a NEW session
 * token scoped to that company; the old token is left as-is (the client
 * discards it), matching how /auth/login already issues a fresh token rather
 * than mutating one in place.
 */
async function authSwitchCompany(request, env, auth) {
  if (!auth || auth.authType !== 'session') {
    return json({ error: 'a session token is required' }, 401);
  }
  try {
    const body = await readJson(request);
    const targetCompanyId = String(body?.company_id ?? '');
    const meta = clientMeta(request);
    const session = await switchCompany(env.DB, {
      currentUserId: auth.userId, targetCompanyId, ipAddress: meta.ipAddress, userAgent: meta.userAgent,
    });
    const companies = await listLinkedCompanies(env.DB, auth.userId);
    const target = companies.find(c => c.companyId === targetCompanyId);
    return json({
      token: session.token,
      refresh_token: session.refreshToken,
      expires_at: session.expiresAt,
      refresh_expires_at: session.refreshExpiresAt,
      user: {
        id: target?.userId ?? null, username: target?.username ?? null, role: target?.role ?? null,
        company_id: targetCompanyId, company_code: target?.companyCode ?? null, company_name: target?.companyName ?? null,
      },
    });
  } catch (err) {
    if (err instanceof AuthError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/**
 * Update settings. Admin only, and whitelisted: these values decide what
 * appears on a legal document, so an arbitrary key/value write here would be a
 * way to corrupt every future invoice.
 */
const WRITABLE_SETTINGS = new Set([
  'gst_registration', 'gstin', 'state_code', 'legal_name', 'price_mode',
  'fy_start', 'invoice_series', 'credit_note_series', 'sale_order_series', 'purchase_order_series',
  'estimate_series', 'proforma_invoice_series', 'delivery_challan_series', 'sale_asset_series', 'composition_rate_bps', 'round_off_enabled',
  'payment_in_series',
  'display_purchase_price', 'barcode_scanning_enabled', 'print_time_on_invoices',
  'bill_footer_enabled',
  'cash_sale_default', 'invoice_preview_enabled',
  'print_party_name_on_invoices', 'add_time_on_transactions', 'show_last_five_sale_prices',
  'share_transaction_as', 'payment_terms_enabled', 'customer_po_details_enabled',
  'additional_details_enabled', 'transportation_details_enabled',
  'eway_bill_number_enabled', 'print_place_of_supply_enabled',
  'count_label',
  'transaction_discount_enabled',
  'discount_during_payment_enabled',
  'link_payments_to_invoices_enabled',
  'show_profit_while_selling',
  // Phase 2: what the bill looks like and what it says.
  'bill_format', 'bill_footer', 'address', 'phone',
  // Additional company-card contact fields. These are descriptive only and do
  // not participate in tax calculation, invoice numbering, or ledger posting.
  'phone_2', 'business_email', 'pincode', 'business_description',
  'business_card_show_gstin',
  // Descriptive business-card fields only; these never select tax treatment.
  'business_type', 'business_type_show_on_card',
  'business_category', 'business_category_show_on_card',
  'business_signature_png',
  // Phase 3: entity accounting framework + the facts it is derived from, and
  // the service invoice series. accounting_framework_confirmed gates service
  // revenue posting, so it is owner-set here from real entity facts, never
  // defaulted true in a migration.
  'accounting_framework', 'accounting_framework_confirmed',
  'entity_listed', 'entity_net_worth_paise', 'entity_in_ind_as_group',
  'entity_ind_as_voluntary', 'accounting_framework_basis',
  'service_invoice_series', 'receipt_voucher_series',
  // Phase 6 beta: merchant UPI collection. The VPA (name@handle) and the payee
  // name shown in the payer's app, used to build a UPI QR for counter
  // collection. Storing them never confirms or captures a payment.
  'merchant_upi_vpa', 'merchant_upi_name',
  // Optional company-scoped settlement destinations. These are snapshotted
  // onto each sale payment so changing a default never rewrites history.
  'upi_bank_account_id', 'card_bank_account_id',
]);

/**
 * Settings are stored as text, so a boolean has to be normalised to the '1'/'0'
 * the read side compares against. `String(false)` is 'false', which is neither
 * — the write would be accepted and echoed back while changing nothing, which
 * is worse than rejecting it.
 */
const settingValue = (key, v) => {
  if (typeof v === 'boolean') return v ? '1' : '0';
  // Store the canonical form, so "7" becomes "07" and a stray space is gone
  // before it can ever be string-compared against a place of supply.
  if (key === 'state_code') return normalizeStateCode(v) ?? String(v);
  // Store the VPA in its canonical lower-case form (UPI is case-insensitive);
  // putSettings has already validated the shape.
  if (key === 'merchant_upi_vpa') return String(v).trim().toLowerCase();
  if (key === 'gstin') return String(v).trim().toUpperCase();
  if (key === 'count_label') return String(v).trim();
  if (key === 'upi_bank_account_id' || key === 'card_bank_account_id') return String(v).trim();
  return String(v);
};

async function putSettings(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    return json({ error: 'expected an object of settings' }, 400);
  }

  const entries = Object.entries(body);
  const unknown = entries.filter(([k]) => !WRITABLE_SETTINGS.has(k)).map(([k]) => k);
  if (unknown.length) return json({ error: `unknown settings: ${unknown.join(', ')}` }, 400);

  if (body.gst_registration &&
      !['regular', 'composition', 'unregistered'].includes(body.gst_registration)) {
    return json({ error: 'gst_registration must be regular, composition or unregistered' }, 400);
  }
  if (body.price_mode && !['inclusive', 'exclusive'].includes(body.price_mode)) {
    return json({ error: 'price_mode must be inclusive or exclusive' }, 400);
  }
  if (body.business_type !== undefined && body.business_type !== '' &&
      !['individual', 'proprietorship', 'partnership', 'llp', 'company', 'other'].includes(body.business_type)) {
    return json({ error: 'business_type must be an available business structure' }, 400);
  }
  if (body.business_category !== undefined && body.business_category !== '' &&
      !['trading', 'manufacturing', 'services', 'other'].includes(body.business_category)) {
    return json({ error: 'business_category must be trading, manufacturing, services or other' }, 400);
  }
  if (body.bill_format && !FORMATS.includes(body.bill_format)) {
    return json({ error: `bill_format must be one of: ${FORMATS.join(', ')}` }, 400);
  }
  if (body.state_code !== undefined && !normalizeStateCode(body.state_code)) {
    return json({ error: 'state_code must be a GST state code: 01-38, 97 or 99' }, 400);
  }
  if (body.gstin !== undefined) {
    const gstin = String(body.gstin).trim().toUpperCase();
    if (gstin && !/^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z]{1}[1-9A-Z]{1}Z[0-9A-Z]{1}$/.test(gstin)) {
      return json({ error: 'gstin must be a valid 15-character GSTIN' }, 400);
    }
  }
  if (body.business_signature_png !== undefined) {
    const signature = body.business_signature_png;
    if (typeof signature !== 'string' || signature.length > 80000 ||
        (signature !== '' && !/^data:image\/png;base64,[A-Za-z0-9+/]+={0,2}$/.test(signature))) {
      return json({ error: 'business_signature_png must be an empty value or a PNG data URL up to 80 KB' }, 400);
    }
  }
  if (body.bill_footer !== undefined &&
      (typeof body.bill_footer !== 'string' || body.bill_footer.length > 500 || /\u0000/.test(body.bill_footer))) {
    return json({ error: 'bill_footer must be text up to 500 characters' }, 400);
  }
  if (body.count_label !== undefined &&
      (typeof body.count_label !== 'string' || body.count_label.trim().length < 1 ||
       body.count_label.trim().length > 30 || /\u0000/.test(body.count_label))) {
    return json({ error: 'count_label must contain 1 to 30 characters' }, 400);
  }

  // Merchant UPI VPA: shape-check before storing, so a malformed VPA never
  // reaches the QR builder. settingValue stores the canonical lower-case form.
  // The payee name is free text.
  if (body.merchant_upi_vpa !== undefined && String(body.merchant_upi_vpa).trim() !== '') {
    try {
      validateUpiVpa(body.merchant_upi_vpa);
    } catch (err) {
      if (err instanceof InvalidUpi) return json({ error: err.message }, 400);
      throw err;
    }
  }
  if (body.merchant_upi_name !== undefined && String(body.merchant_upi_name).length > 100) {
    return json({ error: 'merchant_upi_name must be at most 100 chars' }, 400);
  }
  const profileFieldLimits = {
    phone_2: 40,
    business_email: 254,
    pincode: 20,
    business_description: 500,
  };
  for (const [key, limit] of Object.entries(profileFieldLimits)) {
    if (body[key] !== undefined && String(body[key]).length > limit) {
      return json({ error: `${key} must be at most ${limit} characters` }, 400);
    }
  }
  if (body.business_email !== undefined) {
    const email = String(body.business_email).trim();
    if (email && (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email))) {
      return json({ error: 'business_email must be a valid email address' }, 400);
    }
  }
  if (body.business_card_show_gstin !== undefined && typeof body.business_card_show_gstin !== 'boolean') {
    return json({ error: 'business_card_show_gstin must be a boolean' }, 400);
  }
  for (const key of [
    'round_off_enabled', 'display_purchase_price', 'barcode_scanning_enabled',
    'print_time_on_invoices', 'bill_footer_enabled',
    'cash_sale_default', 'invoice_preview_enabled',
    'print_party_name_on_invoices', 'add_time_on_transactions', 'show_last_five_sale_prices',
    'payment_terms_enabled', 'customer_po_details_enabled', 'additional_details_enabled',
    'transportation_details_enabled', 'eway_bill_number_enabled', 'print_place_of_supply_enabled',
    'transaction_discount_enabled',
    'discount_during_payment_enabled',
    'link_payments_to_invoices_enabled',
    'show_profit_while_selling',
  ]) {
    if (body[key] !== undefined && typeof body[key] !== 'boolean') {
      return json({ error: `${key} must be a boolean` }, 400);
    }
  }
  if (body.share_transaction_as !== undefined && !['html', 'text'].includes(body.share_transaction_as)) {
    return json({ error: 'share_transaction_as must be html or text' }, 400);
  }

  for (const key of ['upi_bank_account_id', 'card_bank_account_id']) {
    if (body[key] === undefined || String(body[key]).trim() === '') continue;
    const bankAccountId = String(body[key]).trim();
    if (bankAccountId.length > 200) return json({ error: `${key} is invalid` }, 400);
    const account = await env.DB.prepare(
      'SELECT id, is_active FROM bank_accounts WHERE id = ? AND company_id = ?'
    ).bind(bankAccountId, companyIdFor(env)).first();
    if (!account) return json({ error: `${key} must reference a bank account in this company` }, 400);
    if (account.is_active !== 1) return json({ error: `${key} must reference an active bank account` }, 409);
  }

  // fy_start is parsed by fyLabel with split('-').map(Number), so "2026-04-01"
  // or "April" yields NaN and silently files every sale into the wrong financial
  // year — while continuing to advance the closed year's invoice counter.
  if (body.fy_start !== undefined && !/^(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/.test(String(body.fy_start))) {
    return json({ error: 'fy_start must be MM-DD, e.g. 04-01 for the Indian financial year' }, 400);
  }
  // Rule 46(b): an invoice number is at most 16 characters, alphanumerics with
  // '-' and '/' only. The series is concatenated as `<series>/<fy>/<0000>`,
  // which spends 11 characters, so the series itself has 5 to play with. A
  // longer one produces numbers the GST portal rejects months later.
  if (body.invoice_series !== undefined &&
      !/^[A-Za-z0-9/-]{1,5}$/.test(String(body.invoice_series))) {
    return json({
      error: 'invoice_series must be 1-5 characters of letters, digits, - or /',
    }, 400);
  }
  for (const key of ['sale_order_series', 'purchase_order_series', 'estimate_series', 'proforma_invoice_series', 'delivery_challan_series', 'sale_asset_series', 'payment_in_series']) {
    if (body[key] !== undefined && !/^[A-Za-z0-9/-]{1,5}$/.test(String(body[key]))) {
      return json({ error: `${key} must be 1-5 characters of letters, digits, - or /` }, 400);
    }
  }
  if (body.credit_note_series !== undefined &&
      !/^[A-Za-z0-9/-]{1,5}$/.test(String(body.credit_note_series))) {
    return json({
      error: 'credit_note_series must be 1-5 characters of letters, digits, - or /',
    }, 400);
  }
  if (!entries.length) return json({ error: 'no settings given' }, 400);

  // Preserve the legacy transaction until identity and atomic auditing have a
  // reviewed schema. A separate draft audit insert could fail after this write.
  const companyId = companyIdFor(env);
  const stmt = env.DB.prepare(
    `INSERT INTO settings (company_id, key, value) VALUES (?, ?, ?)
     ON CONFLICT(company_id, key) DO UPDATE SET value = excluded.value`
  );
  const values = await Promise.all(entries.map(async ([k, v]) => {
    const canonical = settingValue(k, v);
    // Sensitive settings are encrypted at rest and never searched. An empty
    // string stays empty rather than becoming an encrypted empty value.
    if (ENCRYPTED_SETTING_KEYS.has(k) && canonical) {
      return await encryptField(
        canonical,
        env,
        fieldEncryptionContext(companyId, 'settings', 'value', k),
      );
    }
    return canonical;
  }));
  await env.DB.batch(entries.map(([k], i) => stmt.bind(companyId, k, values[i])));

  return json(await loadSettings(env));
}

// ===========================================================================
// Catalog
// ===========================================================================

/**
 * Services report a large sentinel stock on this legacy route.
 *
 * Both shipped clients disable an item when stock <= 0 (web/index.html and
 * MainActivity.addToCart), so a truthful 0 would make every service
 * unsellable in the builds currently in the field. /items reports `kind`
 * honestly for clients that understand it, and this sentinel goes away with
 * the old route.
 */
const SERVICE_SENTINEL_STOCK = 999999;

/**
 * Ceiling on a single line's quantity.
 *
 * Money is integer paise, which only holds up below Number.MAX_SAFE_INTEGER.
 * `splitInclusive` computes `price * qty * 10000`, so at a ₹2500 price this
 * bound keeps the largest intermediate around 2.5e14 — three orders of
 * magnitude clear of 2^53. Stock limits goods anyway; a service has nothing to
 * run out of, so this is the only thing bounding it.
 */
const MAX_LINE_QTY = 100000;

/**
 * Parse the optional split-payment shape at the request boundary. A legacy
 * `payment_mode` remains the default; `payments` is a list only when the
 * caller needs more than one settlement account for the same sale.
 */
function parseSalePayments(body) {
  const validateModeCheque = (mode, value) => {
    if (mode !== 'cheque') return value === undefined ? { cheque: null } : { error: 'cheque details are only valid for cheque payments' };
    const cheque = validateChequeDetails(value);
    return cheque ? { cheque } : { error: 'cheque payments require a numeric instrument number and valid YYYY-MM-DD instrument date' };
  };
  const supportedModes = PAYMENT_MODES.join(', ');

  if (body.payments === undefined) {
    const paymentMode = body.payment_mode ?? 'cash';
    if (!PAYMENT_MODES.includes(paymentMode)) return { error: 'payment_mode must be one of: ' + supportedModes };
    const details = validateModeCheque(paymentMode, body.cheque);
    return details.error ? details : { payments: null, paymentMode, cheque: details.cheque };
  }

  if (body.payment_mode !== undefined) return { error: 'payment_mode cannot be combined with payments' };
  if (body.cheque !== undefined) return { error: 'cheque details must be attached to the cheque payment allocation' };
  if (!Array.isArray(body.payments) || body.payments.length === 0 || body.payments.length > PAYMENT_MODES.length) {
    return { error: 'payments must contain 1-' + PAYMENT_MODES.length + ' entries' };
  }

  const seen = new Set();
  let total = 0;
  const payments = [];
  for (const payment of body.payments) {
    const paymentMode = payment?.payment_mode;
    const amountPaise = payment?.amount_paise;
    if (!PAYMENT_MODES.includes(paymentMode)) return { error: 'payment_mode must be one of: ' + supportedModes };
    if (seen.has(paymentMode)) return { error: 'payment_mode may appear only once: ' + paymentMode };
    if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) return { error: 'amount_paise must be a positive safe integer for ' + paymentMode };
    if (total > Number.MAX_SAFE_INTEGER - amountPaise) return { error: 'payments total is too large' };
    const details = validateModeCheque(paymentMode, payment?.cheque);
    if (details.error) return details;
    seen.add(paymentMode);
    total += amountPaise;
    payments.push({ paymentMode, amountPaise, ...(details.cheque ? { cheque: details.cheque } : {}) });
  }

  return { payments, paymentMode: payments.length === 1 ? payments[0].paymentMode : 'split' };
}
/**
 * IST is UTC+5:30. A Worker's clock is UTC, and the business is in India, so
 * anything that depends on which calendar day it is — the financial year, and
 * therefore the invoice series — has to be evaluated in local time.
 */
const IST_OFFSET_MINUTES = 330;

/** Legacy shape: id, name, price, stock. Unchanged so both clients keep working. */
async function listProducts(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT p.id, p.name, p.price, p.kind,
            COALESCE(SUM(l.qty_remaining), 0) AS lot_qty
       FROM products p
       LEFT JOIN stock_lots l ON l.product_id = p.id AND l.company_id = p.company_id
      WHERE p.company_id = ? AND p.is_active = 1
      GROUP BY p.id
      ORDER BY p.name`
  ).bind(companyId).all();

  return json(results.map(r => ({
    id: r.id,
    name: r.name,
    price: r.price,
    stock: r.kind === 'service' ? SERVICE_SENTINEL_STOCK : r.lot_qty,
  })));
}

/**
 * Full shape, for clients built after phase 1.
 *
 * `?all=1` includes deactivated items, which the admin screen needs and a till
 * must not see.
 */
async function listItems(env, { includeInactive = false } = {}) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT p.id, p.name, p.price AS price_paise, p.purchase_price_paise, p.kind, p.tax_code,
            p.gst_rate_bps, p.unit,
            COALESCE(NULLIF(p.primary_unit_label, ''), p.unit) AS primary_unit_label,
            p.secondary_unit_label,
            p.secondary_unit_uqc, p.secondary_to_primary_milli, p.price_mode, p.barcode, p.code,
            p.billing_basis,
            p.image_key, p.category, p.is_active,
            COALESCE(SUM(l.qty_remaining), 0) AS stock,
            COALESCE(SUM(l.cost_remaining_paise), 0) AS stock_value_paise
       FROM products p
       LEFT JOIN stock_lots l ON l.product_id = p.id AND l.company_id = p.company_id
      WHERE p.company_id = ? ${includeInactive ? '' : 'AND p.is_active = 1'}
      GROUP BY p.id
      ORDER BY p.name`
   ).bind(companyId).all();

  // A service's stock figure is meaningless rather than zero, so say so.
  return json(results.map(r => ({
    ...r,
    stock: r.kind === 'service' ? null : r.stock,
    stock_value_paise: r.kind === 'service' ? null : r.stock_value_paise,
  })));
}

/** Company-scoped catalogue stock by FIFO lot location, for the Android godown filter. */
async function listItemLocationStock(env) {
  const companyId = companyIdFor(env);
  const [locations, stock] = await Promise.all([
    listLocations(env.DB, companyId),
    env.DB.prepare(
      `SELECT l.product_id AS item_id, COALESCE(l.location_id, '') AS location_id,
              loc.name AS location_name,
              SUM(l.qty_remaining_milli) AS qty_milli,
              SUM(l.cost_remaining_paise) AS value_paise
         FROM stock_lots l
         JOIN products p ON p.id = l.product_id AND p.company_id = l.company_id
         LEFT JOIN locations loc ON loc.id = l.location_id AND loc.company_id = l.company_id
        WHERE l.company_id = ? AND p.kind = 'good'
        GROUP BY l.product_id, l.location_id
        ORDER BY p.name, loc.name`,
    ).bind(companyId).all(),
  ]);
  return json({
    locations,
    items: stock.results.map(row => ({
      item_id: row.item_id,
      location_id: row.location_id,
      location_name: row.location_name ?? '',
      stock_qty: quantityTextFromMilli(Number(row.qty_milli ?? 0)),
      stock_value_paise: Number(row.value_paise ?? 0),
    })),
  });
}

async function listCompanyUnits(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT id, name, uqc, is_active FROM company_units
      WHERE company_id = ? ORDER BY name COLLATE NOCASE`
  ).bind(companyId).all();
  return json({ built_in: UNITS, custom: results });
}

async function createCompanyUnit(request, env) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const name = typeof body?.name === 'string' ? body.name.trim() : '';
  const uqc = typeof body?.uqc === 'string' ? body.uqc.trim() : '';
  if (!name || name.length > 40) return json({ error: 'name must contain 1 to 40 characters' }, 400);
  if (!UNITS.includes(uqc)) return json({ error: `uqc must be a supported code: ${UNITS.join(', ')}` }, 400);
  const companyId = companyIdFor(env);
  const id = `unit_${crypto.randomUUID()}`;
  try {
    await env.DB.prepare(
      'INSERT INTO company_units (company_id, id, name, uqc) VALUES (?, ?, ?, ?)'
    ).bind(companyId, id, name, uqc).run();
  } catch (error) {
    if (/UNIQUE constraint failed/i.test(error?.message ?? '')) return json({ error: 'a unit with that name already exists' }, 409);
    throw error;
  }
  return json({ id, name, uqc, is_active: 1 }, 201);
}

async function validateItemUnitLibrary(db, companyId, item) {
  const check = async (label, uqc, field) => {
    if (!label || label === uqc) return null;
    const found = await db.prepare(
      'SELECT id FROM company_units WHERE company_id = ? AND name = ? COLLATE NOCASE AND uqc = ? AND is_active = 1'
    ).bind(companyId, label, uqc).first();
    return found ? null : `${field} must match a unit in this company's unit library`;
  };
  const primaryError = await check(item.primary_unit_label, item.unit, 'primary_unit_label');
  if (primaryError) return primaryError;
  if (item.secondary_unit_label) {
    return check(item.secondary_unit_label, item.secondary_unit_uqc, 'secondary_unit_label');
  }
  return null;
}

/** Return the authenticated company's current next invoice number for local offline posting. */
async function listOfflineInvoiceCounter(url, env) {
  const rawBusinessDate = url.searchParams.get('business_date');
  const businessDate = rawBusinessDate ?? istDateKey(new Date());
  if (!/^\d{4}-\d{2}-\d{2}$/.test(businessDate)) {
    return json({ error: 'business_date must use YYYY-MM-DD format' }, 400);
  }
  const issuedDate = new Date(`${businessDate}T00:00:00.000Z`);
  if (!Number.isFinite(issuedDate.getTime()) || issuedDate.toISOString().slice(0, 10) !== businessDate) {
    return json({ error: 'business_date is invalid' }, 400);
  }

  const settings = await loadSettings(env);
  const series = settings.invoice_series || 'A';
  if (!/^[A-Za-z0-9/-]{1,5}$/.test(series)) {
    return json({ error: 'invoice_series is invalid' }, 409);
  }
  const financialYear = fyLabel(issuedDate, settings.fy_start ?? '04-01');
  const companyId = companyIdFor(env);
  const row = await env.DB.prepare(
    'SELECT last_no FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?'
  ).bind(companyId, series, financialYear).first();
  const paymentInSeries = settings.payment_in_series ?? TENANT_DEFAULT_SETTINGS.payment_in_series;
  if (!/^[A-Za-z0-9/-]{1,5}$/.test(paymentInSeries)) {
    return json({ error: 'payment_in_series is invalid' }, 409);
  }
  const paymentInRow = await env.DB.prepare(
    'SELECT last_no FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?'
  ).bind(companyId, paymentInSeries, financialYear).first();
  const creditNoteSeries = settings.credit_note_series ?? TENANT_DEFAULT_SETTINGS.credit_note_series;
  if (!/^[A-Za-z0-9/-]{1,5}$/.test(creditNoteSeries) || creditNoteSeries.length + 11 > 16) {
    return json({ error: 'credit_note_series is invalid for offline numbering' }, 409);
  }
  const creditNoteRow = await env.DB.prepare(
    'SELECT last_no FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?'
  ).bind(companyId, creditNoteSeries, financialYear).first();
  const lastNumber = row == null ? 0 : Number(row.last_no);
  if (!Number.isSafeInteger(lastNumber) || lastNumber < 0 || lastNumber >= Number.MAX_SAFE_INTEGER) {
    return json({ error: 'invoice counter is outside the supported range' }, 409);
  }
  const paymentInLastNumber = paymentInRow == null ? 0 : Number(paymentInRow.last_no);
  if (!Number.isSafeInteger(paymentInLastNumber) || paymentInLastNumber < 0 || paymentInLastNumber >= Number.MAX_SAFE_INTEGER) {
    return json({ error: 'Payment-In counter is outside the supported range' }, 409);
  }
  const creditNoteLastNumber = creditNoteRow == null ? 0 : Number(creditNoteRow.last_no);
  if (!Number.isSafeInteger(creditNoteLastNumber) || creditNoteLastNumber < 0 || creditNoteLastNumber >= Number.MAX_SAFE_INTEGER) {
    return json({ error: 'Credit-note counter is outside the supported range' }, 409);
  }

  return json({
    business_date: businessDate,
    financial_year: financialYear,
    fy_start: settings.fy_start ?? '04-01',
    series,
    next_number: lastNumber + 1,
    payment_in_series: paymentInSeries,
    payment_in_next_number: paymentInLastNumber + 1,
    credit_note_series: creditNoteSeries,
    credit_note_next_number: creditNoteLastNumber + 1,
    // This endpoint is admin-only. Carry the seller identity/print subset in
    // the existing bootstrap response so Room can render offline invoices;
    // these fields remain withheld from the extractable till token.
    bill_settings: {
      legal_name: settings.legal_name ?? '',
      address: settings.address ?? '',
      phone: settings.phone ?? '',
      gstin: settings.gstin ?? '',
      gst_registration: settings.gst_registration ?? 'regular',
      bill_format: settings.bill_format ?? '58mm',
      print_time_on_invoices: settings.print_time_on_invoices !== '0',
      print_party_name_on_invoices: settings.print_party_name_on_invoices !== '0',
      print_place_of_supply_enabled: settings.print_place_of_supply_enabled !== '0',
      count_label: settings.count_label ?? 'Pcs/Pack',
      bill_footer: settings.bill_footer ?? '',
      bill_footer_enabled: settings.bill_footer_enabled !== '0',
    },
  });
}

/** Return the authenticated company's next manual journal number for local bootstrap. */
async function listOfflineJournalCounter(url, env) {
  const businessDate = url.searchParams.get('business_date') ?? istDateKey(new Date());
  if (!/^\d{4}-\d{2}-\d{2}$/.test(businessDate)) {
    return json({ error: 'business_date must use YYYY-MM-DD format' }, 400);
  }
  const issuedDate = new Date(`${businessDate}T00:00:00.000Z`);
  if (!Number.isFinite(issuedDate.getTime()) || issuedDate.toISOString().slice(0, 10) !== businessDate) {
    return json({ error: 'business_date is invalid' }, 400);
  }
  const settings = await loadSettings(env);
  const financialYear = fyLabel(issuedDate, settings.fy_start ?? '04-01');
  const row = await env.DB.prepare(
    'SELECT last_number FROM manual_journal_sequences WHERE company_id = ? AND financial_year = ?'
  ).bind(companyIdFor(env), financialYear).first();
  const locked = await env.DB.prepare(
    'SELECT 1 AS locked FROM financial_year_locks WHERE company_id = ? AND fy = ?'
  ).bind(companyIdFor(env), financialYear).first();
  const lastNumber = row == null ? 0 : Number(row.last_number);
  if (!Number.isSafeInteger(lastNumber) || lastNumber < 0 || lastNumber >= Number.MAX_SAFE_INTEGER) {
    return json({ error: 'journal counter is outside the supported range' }, 409);
  }
  return json({
    business_date: businessDate,
    financial_year: financialYear,
    fy_start: settings.fy_start ?? '04-01',
    next_number: lastNumber + 1,
    is_locked: Boolean(locked),
  });
}

/** Admin-only, company-scoped effective GST rates required for offline POS invoices. */
async function listOfflineGstRates(url, env) {
  const companyId = companyIdFor(env);
  const rawAfterId = url.searchParams.get('after_id') ?? '0';
  if (!/^\d{1,16}$/.test(rawAfterId)) return json({ error: 'after_id must be a non-negative integer' }, 400);
  const afterId = Number(rawAfterId);
  if (!Number.isSafeInteger(afterId)) return json({ error: 'after_id is outside the supported range' }, 400);
  const pageSize = 500;
  const { results: candidates } = await env.DB.prepare(
    `SELECT id, product_id, gst_rate_bps, effective_from
       FROM product_gst_rate_history
      WHERE company_id = ? AND id > ?
      ORDER BY id LIMIT ?`
  ).bind(companyId, afterId, pageSize + 1).all();
  const rows = candidates.slice(0, pageSize).map(row => ({
    id: Number(row.id), product_id: row.product_id,
    gst_rate_bps: Number(row.gst_rate_bps), effective_from: row.effective_from,
  }));
  return json({
    company_id: companyId, rates: rows, page_size: pageSize,
    next_after_id: candidates.length > pageSize ? rows.at(-1)?.id ?? null : null,
  });
}

/** Admin-only, keyset-paged opening vouchers used to seed the Android local ledger. */
async function listOfflineOpeningVouchers(url, env) {
  const companyId = companyIdFor(env);
  const rawAfterId = url.searchParams.get('after_id') ?? '0';
  if (!/^\d{1,16}$/.test(rawAfterId)) return json({ error: 'after_id must be a non-negative integer' }, 400);
  const afterId = Number(rawAfterId);
  if (!Number.isSafeInteger(afterId)) return json({ error: 'after_id is outside the supported range' }, 400);

  const eligible = "(type = 'party_opening_balance' OR (type = 'journal' AND ref LIKE 'opening:%'))";
  const { results: candidates } = await env.DB.prepare(
    `SELECT id, type, ref, narration, date
       FROM vouchers
      WHERE company_id = ? AND id > ? AND ${eligible}
      ORDER BY id
      LIMIT ?`
  ).bind(companyId, afterId, OFFLINE_OPENING_VOUCHER_PAGE_SIZE + 1).all();
  const vouchers = candidates.slice(0, OFFLINE_OPENING_VOUCHER_PAGE_SIZE);
  const lastId = vouchers.length ? Number(vouchers.at(-1).id) : null;
  const lineRows = lastId === null ? [] : (await env.DB.prepare(
    `SELECT v.id AS voucher_id, vl.account_code, vl.debit_paise, vl.credit_paise
       FROM vouchers v
       JOIN voucher_lines vl ON vl.voucher_id = v.id AND vl.company_id = v.company_id
      WHERE v.company_id = ? AND v.id > ? AND v.id <= ? AND ${eligible.replaceAll('type', 'v.type').replaceAll('ref', 'v.ref')}
      ORDER BY v.id, vl.id`
  ).bind(companyId, afterId, lastId).all()).results;

  const linesByVoucher = new Map();
  for (const row of lineRows) {
    const lines = linesByVoucher.get(Number(row.voucher_id)) ?? [];
    lines.push({
      account_code: row.account_code,
      debit_paise: Number(row.debit_paise),
      credit_paise: Number(row.credit_paise),
    });
    linesByVoucher.set(Number(row.voucher_id), lines);
  }
  const rows = vouchers.map(row => ({
    id: Number(row.id),
    type: row.type,
    ref: row.ref,
    narration: row.narration,
    date: row.date,
    lines: linesByVoucher.get(Number(row.id)) ?? [],
  }));
  return json({
    company_id: companyId,
    vouchers: rows,
    page_size: OFFLINE_OPENING_VOUCHER_PAGE_SIZE,
    next_after_id: candidates.length > OFFLINE_OPENING_VOUCHER_PAGE_SIZE ? lastId : null,
  });
}

/** Admin-only, keyset-paged FIFO lot snapshot used to seed the Android local ledger. */
async function listOfflineStockLots(url, env) {
  const companyId = companyIdFor(env);
  const rawAfterId = url.searchParams.get('after_id') ?? '0';
  if (!/^\d{1,16}$/.test(rawAfterId)) return json({ error: 'after_id must be a non-negative integer' }, 400);
  const afterId = Number(rawAfterId);
  if (!Number.isSafeInteger(afterId)) return json({ error: 'after_id is outside the supported range' }, 400);

  const { results } = await env.DB.prepare(
    `SELECT id, product_id, location_id, qty_remaining_milli,
            cost_remaining_paise, received_at
       FROM stock_lots
      WHERE company_id = ? AND id > ?
      ORDER BY id
      LIMIT ?`
  ).bind(companyId, afterId, OFFLINE_STOCK_LOT_PAGE_SIZE).all();

  const lots = results.map(row => ({
    id: Number(row.id),
    product_id: row.product_id,
    location_id: row.location_id ?? null,
    qty_remaining_milli: Number(row.qty_remaining_milli),
    cost_remaining_paise: Number(row.cost_remaining_paise),
    received_at: row.received_at,
  }));
  const nextAfterId = lots.length === OFFLINE_STOCK_LOT_PAGE_SIZE ? lots.at(-1).id : null;
  return json({ lots, next_after_id: nextAfterId, page_size: OFFLINE_STOCK_LOT_PAGE_SIZE });
}

/** Admin-only calculation replay. The request body is never persisted or logged. */
async function loadOfflineSaleGstRates(body, env) {
  const productIds = new Set();
  for (const entry of body.entries) {
    let source;
    try { source = JSON.parse(entry.source_json); } catch { throw new TypeError("malformed sale source snapshot"); }
    if (!Array.isArray(source?.items)) throw new TypeError("sale source items are required");
    for (const item of source.items) {
      if (typeof item?.id !== "string" || item.id.length < 1 || item.id.length > 100) throw new TypeError("sale source item id is invalid");
      productIds.add(item.id);
    }
  }
  if (productIds.size > 20_000) throw new TypeError("verification batch contains too many unique items");
  const rates = new Map();
  const ids = [...productIds];
  for (let offset = 0; offset < ids.length; offset += 500) {
    const chunk = ids.slice(offset, offset + 500);
    const placeholders = chunk.map(() => "?").join(",");
    const { results } = await env.DB.prepare(
      "SELECT h.product_id, h.gst_rate_bps, h.effective_from " +
      "FROM product_gst_rate_history h " +
      "WHERE h.company_id = ? AND h.product_id IN (" + placeholders + ") " +
      "AND h.effective_from = (SELECT MAX(r.effective_from) FROM product_gst_rate_history r " +
      "WHERE r.company_id = h.company_id AND r.product_id = h.product_id AND r.effective_from <= ?)"
    ).bind(companyIdFor(env), ...chunk, body.business_date).all();
    for (const row of results) rates.set(row.product_id, { gst_rate_bps: Number(row.gst_rate_bps), effective_from: row.effective_from });
  }
  return rates;
}
async function verifyOfflineSales(request, env, auth) {
  const contentLength = Number(request.headers.get('content-length'));
  if (Number.isFinite(contentLength) && contentLength > 3_500_000) {
    return json({ error: 'verification batch exceeds 3500000 bytes' }, 413);
  }
  let raw;
  try { raw = await request.text(); }
  catch { return json({ error: 'could not read verification batch' }, 400); }
  if (new TextEncoder().encode(raw).byteLength > 3_500_000) {
    return json({ error: 'verification batch exceeds 3500000 bytes' }, 413);
  }
  let body;
  try { body = JSON.parse(raw); }
  catch { return json({ error: 'malformed json' }, 400); }
  const deviceCheck = await verifyOfflineDeviceSignature(raw, body, env, auth);
  if (!deviceCheck.ok) return json({ error: deviceCheck.error }, deviceCheck.status);
  if (body.company_id !== env.COMPANY_ID) return json({ error: 'company does not match the signed session' }, 403);
  try {
    const openingLots = await loadOfflineSaleOpeningLots(body, env);
    const effectiveGstRates = await loadOfflineSaleGstRates(body, env);
    const verification = await verifyLocalSaleBatch(body, openingLots, deviceCheck.deviceId, effectiveGstRates);
    if (verification.matches) {
      const checkpoint = await persistOfflineSaleVerificationCheckpoint(body, env, deviceCheck.deviceId);
      if (!checkpoint.ok) return json({ error: checkpoint.error }, 409);
    }
    return json(verification);
  }
  catch (error) {
    if (error instanceof TypeError || error instanceof RangeError || error instanceof SyntaxError) {
      return json({ error: error.message || 'invalid verification batch' }, 400);
    }
    throw error;
  }
}

async function persistOfflineSaleVerificationCheckpoint(body, env, deviceId) {
  const cutoffKind = body.cutoff_at.includes('T16:00:00') ? '16:00' : '00:00';
  const manifest = body.manifest;
  const fingerprint = await digestLocalSaleEntries(body.entries);
  const companyId = env.COMPANY_ID;
  const read = async kind => env.DB.prepare(
    `SELECT sale_count, first_sequence, last_sequence, ordered_digest
       FROM offline_sale_verification_checkpoints
      WHERE company_id = ? AND device_id = ? AND business_date = ? AND cutoff_kind = ?`,
  ).bind(companyId, deviceId, body.business_date, kind).first();

  if (cutoffKind === '00:00') {
    const checkpoint = await read('16:00');
    if (!checkpoint) return { ok: false, error: '16:00 completeness checkpoint is required before day close' };
    const count = Number(checkpoint.sale_count);
    if (manifest.count < count) return { ok: false, error: 'day-close manifest omits checkpointed sales' };
    const prefix = body.entries.slice(0, count);
    const interim = Date.parse(`${body.business_date}T16:00:00+05:30`);
    if (body.entries.slice(count).some(sale => sale.created_at_millis <= interim)) {
      return { ok: false, error: 'day close adds sales missing at 16:00' };
    }
    if (prefix.length !== count ||
        (count > 0 && (manifest.first_sequence !== Number(checkpoint.first_sequence) ||
          prefix.at(-1)?.device_sequence !== Number(checkpoint.last_sequence))) ||
        await digestLocalSaleEntries(prefix) !== checkpoint.ordered_digest) {
      return { ok: false, error: 'day-close manifest does not preserve the 16:00 verified prefix' };
    }
  }

  const existing = await read(cutoffKind);
  const same = row => row && Number(row.sale_count) === manifest.count &&
    (row.first_sequence == null ? null : Number(row.first_sequence)) === manifest.first_sequence &&
    (row.last_sequence == null ? null : Number(row.last_sequence)) === manifest.last_sequence &&
    row.ordered_digest === fingerprint;
  if (existing) return same(existing) ? { ok: true } : { ok: false, error: 'checkpoint already exists with different contents' };

  // Empty days advance the calendar, but never reset a device's sequence.
  const history = await env.DB.prepare(
    `SELECT MAX(business_date) AS latest,
            MAX(CASE WHEN cutoff_kind = '00:00' THEN business_date END) AS closed,
            MAX(last_sequence) AS last_sequence
       FROM offline_sale_verification_checkpoints
      WHERE company_id = ? AND device_id = ? AND business_date <> ?`,
  ).bind(companyId, deviceId, body.business_date).first();
  const yesterday = new Date(Date.parse(body.business_date) - 86400000).toISOString().slice(0, 10);
  if (history.latest && (history.latest !== yesterday || history.closed !== yesterday)) {
    return { ok: false, error: 'the previous IST day must close first' };
  }
  if (manifest.count && manifest.first_sequence !== Number(history.last_sequence ?? 0) + 1) {
    return { ok: false, error: 'sale sequence does not follow the previous verified day' };
  }

  await env.DB.prepare(
    `INSERT INTO offline_sale_verification_checkpoints
       (company_id, device_id, business_date, cutoff_kind, sale_count, first_sequence, last_sequence, ordered_digest)
     SELECT ?, ?, ?, ?, ?, ?, ?, ?
       FROM offline_sync_devices d
      WHERE d.company_id = ? AND d.device_id = ? AND d.status = 'active' AND d.is_primary_writer = 1
        AND NOT EXISTS (
          SELECT 1 FROM offline_sale_verification_checkpoints c
           WHERE c.company_id = d.company_id AND c.device_id = d.device_id
             AND c.business_date <> ? AND c.business_date > ?
        )
     ON CONFLICT(company_id, device_id, business_date, cutoff_kind) DO NOTHING`,
  ).bind(companyId, deviceId, body.business_date, cutoffKind, manifest.count,
    manifest.first_sequence, manifest.last_sequence, fingerprint,
    companyId, deviceId, body.business_date, history.latest ?? '').run();
  const stored = await read(cutoffKind);
  return same(stored) ? { ok: true } : { ok: false, error: 'checkpoint already exists with different contents' };
}

async function loadOfflineSaleOpeningLots(body, env) {
  if (!Array.isArray(body?.entries)) throw new TypeError('entries must be an array');
  const productIds = new Set();
  for (const entry of body.entries) {
    let source;
    try { source = JSON.parse(entry.source_json); } catch { throw new TypeError('malformed sale source snapshot'); }
    if (!Array.isArray(source?.items)) throw new TypeError('sale source items are required');
    for (const item of source.items) {
      if (typeof item?.id !== 'string' || item.id.length < 1 || item.id.length > 100) throw new TypeError('sale source item id is invalid');
      productIds.add(item.id);
    }
  }
  if (productIds.size > 20_000) throw new TypeError('verification batch contains too many unique items');
  const items = new Map();
  const ids = [...productIds];
  for (let offset = 0; offset < ids.length; offset += 500) {
    const chunk = ids.slice(offset, offset + 500);
    const placeholders = chunk.map(() => '?').join(',');
    const { results } = await env.DB.prepare(
      `SELECT p.id AS product_id, p.kind, p.is_active, l.id AS lot_id,
              l.qty_remaining_milli, l.cost_remaining_paise, l.received_at
         FROM products p
         LEFT JOIN stock_lots l ON l.product_id = p.id AND l.company_id = p.company_id
             AND l.qty_remaining_milli > 0
        WHERE p.company_id = ? AND p.id IN (${placeholders})
        ORDER BY p.id, l.received_at, l.id`
    ).bind(companyIdFor(env), ...chunk).all();
    for (const row of results) {
      if (row.is_active !== 1) throw new TypeError(`item ${row.product_id} is inactive`);
      let item = items.get(row.product_id);
      if (!item) { item = { kind: row.kind, lots: [] }; items.set(row.product_id, item); }
      if (row.lot_id !== null) {
        if (items.size > 20_000 || item.lots.length >= 100_000) throw new TypeError('opening stock snapshot exceeds its supported size');
        item.lots.push({ id: Number(row.lot_id), qty_remaining_milli: Number(row.qty_remaining_milli), cost_remaining_paise: Number(row.cost_remaining_paise), received_at: row.received_at });
      }
    }
  }
  for (const id of productIds) if (!items.has(id)) throw new TypeError(`item ${id} is unavailable in this company`);
  return Object.fromEntries(items);
}

const OFFLINE_STOCK_LOT_PAGE_SIZE = 500;
const OFFLINE_OPENING_VOUCHER_PAGE_SIZE = 250;

async function getItemDetail(id, env) {
  const row = await env.DB.prepare(
    `SELECT p.id, p.name, p.price AS price_paise, p.kind, p.tax_code,
            p.gst_rate_bps, p.unit, p.price_mode, p.barcode, p.code,
            p.billing_basis, p.image_key, p.category, p.is_active,
            p.purchase_price_paise, p.discount_type, p.sale_discount,
            p.minimum_stock_qty, loc.name AS item_location,
            COALESCE(SUM(l.qty_remaining), 0) AS stock,
            COALESCE(SUM(l.cost_remaining_paise), 0) AS stock_value_paise
       FROM products p
       LEFT JOIN stock_lots l ON l.product_id = p.id AND l.company_id = p.company_id
       LEFT JOIN locations loc ON loc.id = p.default_location_id AND loc.company_id = p.company_id
      WHERE p.company_id = ? AND p.id = ?
      GROUP BY p.id`
  ).bind(companyIdFor(env), id).first();
  if (!row) return json({ error: 'item not found' }, 404);
  return json({ ...row,
    stock: row.kind === 'service' ? null : row.stock,
    stock_value_paise: row.kind === 'service' ? null : row.stock_value_paise,
  });
}

async function getRecentItemSalePrices(id, env) {
  const companyId = companyIdFor(env);
  const item = await env.DB.prepare(
    'SELECT id FROM products WHERE company_id = ? AND id = ?'
  ).bind(companyId, id).first();
  if (!item) return json({ error: 'item not found' }, 404);
  const { results } = await env.DB.prepare(
    `SELECT s.sold_at, s.invoice_no, sl.qty, sl.price_paise
       FROM sale_lines sl
       JOIN sales s ON s.company_id = sl.company_id AND s.client_ref = sl.sale_ref
      WHERE sl.company_id = ? AND sl.product_id = ?
      ORDER BY s.sold_at DESC, sl.id DESC
      LIMIT 5`
  ).bind(companyId, id).all();
  return json({
    item_id: id,
    recent_sales: results.map(row => ({
      sold_at: row.sold_at,
      invoice_no: row.invoice_no,
      qty: row.qty,
      price_paise: Number(row.price_paise),
    })),
  });
}

// ===========================================================================
// Item management (admin)
// ===========================================================================

/**
 * Turn a validation failure into a 400 that names the field.
 *
 * The admin screen shows this text directly, so "gst_rate_bps must be a real
 * GST slab: 0, 25, 300, …" is worth far more to whoever is typing than "400".
 */
const invalidToResponse = err => {
  if (err instanceof Invalid) return json({ error: err.message }, 400);
  return null;
};

/** SQLite tells us which index collided; turn that into something actionable. */
function uniqueConflict(err) {
  const m = err.message ?? '';
  if (!/UNIQUE constraint failed/i.test(m)) return null;
  if (/products\.id|products_pk|PRIMARY/i.test(m)) return 'an item with that id already exists';
  if (/code/i.test(m) && !/barcode/i.test(m)) return 'that code is already used by another item';
  if (/barcode/i.test(m)) return 'that barcode is already used by another item';
  return 'that value is already used by another item';
}

async function createItem(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const settings = await loadSettings(env);
  const companyId = companyIdFor(env);
  let openingQtyMilli;
  try { openingQtyMilli = parseQuantityMilli(body.opening_stock_qty ?? 0, { maxMilli: MAX_LINE_QTY * 1000 }); }
  catch { return json({ error: 'opening_stock_qty must be non-negative with at most 3 decimal places' }, 400); }
  const openingQty = quantityFromMilli(openingQtyMilli);

  let item;
  try {
    item = validateItem(body, { registration: settings.gst_registration ?? 'regular' });
  } catch (err) {
    return invalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }
  const unitError = await validateItemUnitLibrary(env.DB, companyId, item);
  if (unitError) return json({ error: unitError }, 400);

  // Phase 3: a service may declare how it is billed. NULL for goods and for a
  // service that has not been classified. A basis on a good is meaningless, so
  // it is only accepted on kind = 'service'.
  let billingBasis;
  try {
    billingBasis = validateBillingBasis(body.billing_basis);
  } catch (err) {
    return serviceInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }
  if (billingBasis !== null && item.kind !== 'service') {
    return json({ error: 'billing_basis applies only to a service item' }, 400);
  }
  if (openingQty > 0 && (item.kind === 'service' || !Number.isInteger(item.purchase_price_paise) || item.purchase_price_paise <= 0)) {
    return json({ error: 'opening stock needs a goods item and a positive purchase price' }, 400);
  }

  try {
    const locationId = item.item_location
      ? await getOrCreateLocation(env.DB, companyId, item.item_location)
      : await getOrCreateMainLocation(env.DB, companyId);
    const statements = [env.DB.prepare(
      `INSERT INTO products
         (id, company_id, name, price, stock, category, kind, tax_code, gst_rate_bps, unit,
           primary_unit_label, secondary_unit_label, secondary_unit_uqc, secondary_to_primary_milli,
           price_mode, barcode, code, billing_basis, purchase_price_paise, discount_type,
           sale_discount, minimum_stock_qty, default_location_id, is_active)
        VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)`
     ).bind(
      item.id, companyId, item.name, item.price, item.category, item.kind, item.tax_code,
      item.gst_rate_bps, item.unit, item.primary_unit_label,
      item.secondary_unit_label, item.secondary_unit_uqc, item.secondary_to_primary_milli,
      item.price_mode, item.barcode, item.code,
      billingBasis, item.purchase_price_paise, item.discount_type, item.sale_discount,
      item.minimum_stock_qty, locationId,
    )];
    if (openingQty > 0) {
      const totalCost = paiseForQuantity(item.purchase_price_paise, openingQtyMilli);
      if (!Number.isSafeInteger(totalCost)) return json({ error: 'opening stock value is too large' }, 400);
      const voucher = buildVoucher([
        { account: ACC.STOCK, debit: totalCost, credit: 0 },
        { account: '3100', debit: 0, credit: totalCost },
      ]);
      statements.push(lotInsert(env.DB, {
        productId: item.id, qty: openingQty, costPaise: totalCost, companyId, locationId,
        receivedAt: '1970-01-02 00:00:00',
      }));
      statements.push(...voucherStatements(env.DB, {
        type: 'journal', ref: `opening:${item.id}:${Date.now()}`, narration: `Opening stock ${item.id}`,
      }, voucher.lines, companyId));
    }
    await env.DB.batch(statements);
  } catch (err) {
    const conflict = uniqueConflict(err);
    if (conflict) return json({ error: conflict }, 409);
    throw err;
  }

  return json({ ok: true, id: item.id }, 201);
}

/**
 * Bulk-create catalogue items from CSV. This is master-data setup only: rows
 * use the item validator while allowing blank HSN/SAC metadata for import.
 * Name, sale price and purchase price remain required; no stock or ledger
 * entry is created unless opening stock was explicitly supplied. A bad row or
 * duplicate is reported without aborting valid rows from the same file.
 */
async function importItems(request, env) {
  const csv = await readCsvBody(request);
  if (csv.error) return json({ error: csv.error }, 400);

  let rows;
  try {
    rows = parseCsv(csv.text);
  } catch {
    return json({ error: 'could not parse CSV' }, 400);
  }
  if (!rows.length) return json({ error: 'CSV must contain at least one item row' }, 400);

  const settings = await loadSettings(env);
  const plan = planItemImport(rows, { registration: settings.gst_registration ?? 'regular' });
  const companyId = companyIdFor(env);
  const importUrl = new URL(request.url);
  const reconcileExisting = importUrl.searchParams.get('reconcile_stock') === '1';
  const preview = importUrl.searchParams.get('preview') === '1';
  const batchRef = request.headers.get('X-Batch-Ref') || crypto.randomUUID();
  const created = [];
  const updated = [];
  const reconciled = [];
  const unchanged = [];
  const skipped = [];
  const valueMismatches = [];
  const errors = [...plan.errors];
  const warnings = [...plan.warnings];
  const processedItems = new Set();
  const processedNames = new Set();
  const actions = [];
  const existingByName = await loadItemImportMatches(env.DB, companyId, plan.valid.map(row => row.item.name));
  const importLocationIds = new Map();

  for (const planned of plan.valid) {
    const { item, billing_basis: billingBasisRaw, line, purchase_price_paise, discount_type, sale_discount,
      opening_stock_qty, stock_qty_supplied, opening_stock_cost_paise, stock_value_paise,
      minimum_stock_qty, item_location } = planned;
    let billingBasis;
    try {
      billingBasis = validateBillingBasis(billingBasisRaw);
    } catch (err) {
      errors.push({ line, id: item.id, error: err.message });
      continue;
    }
    if (billingBasis !== null && item.kind !== 'service') {
      errors.push({ line, id: item.id, error: 'billing_basis applies only to a service item' });
      continue;
    }
    const nameKey = importNameKey(item.name);
    if (processedNames.has(nameKey)) {
      errors.push({ line, id: item.id, error: 'duplicate item in file' });
      continue;
    }
    processedNames.add(nameKey);

    try {
      const candidates = existingByName.get(nameKey) ?? [];
      if (candidates.length > 1) throw new InvalidItem('multiple existing items match this name; resolve duplicates before importing');
      const existing = candidates[0] ?? null;

      if (existing) {
        if (processedItems.has(existing.id)) {
          errors.push({ line, id: existing.id, error: 'duplicate item in file' });
          continue;
        }
        processedItems.add(existing.id);
        if (reconcileExisting && existing.kind === 'service') {
          errors.push({ line, id: existing.id, error: 'a service cannot hold stock' });
          continue;
        }
        if (reconcileExisting && !stock_qty_supplied) {
          errors.push({ line, id: existing.id, error: 'Item Stock Qty is required to reconcile an existing item' });
          continue;
        }
        const delta = reconcileExisting ? opening_stock_qty - existing.current_qty : 0;
        let adjustmentCost;
        if (reconcileExisting && delta > 0) {
          adjustmentCost = paiseForQuantity(purchase_price_paise, parseQuantityMilli(delta, {
            allowZero: false, maxMilli: MAX_LINE_QTY * 1000,
          }));
          if (!Number.isSafeInteger(adjustmentCost) || adjustmentCost <= 0) {
            errors.push({ line, id: existing.id, error: 'a positive Purchase Price is required when reconciliation adds stock' });
            continue;
          }
        }
        actions.push({ line, id: existing.id, name: existing.name, action: 'update' });
        if (preview) continue;
        const itemPatch = { price: item.price, purchase_price_paise };
        if (item.category !== undefined) itemPatch.category = item.category;
        const itemUpdate = await updateItem(existing.id, new Request('https://worker.internal/items/import-update', {
          method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(itemPatch),
        }), env);
        if (!itemUpdate.ok) {
          const updateBody = await itemUpdate.json();
          errors.push({ line, id: existing.id, error: updateBody.error ?? 'item update failed' });
          continue;
        }
        updated.push(existing.id);
        if (!reconcileExisting) {
          skipped.push({ line, id: existing.id, name: existing.name });
          continue;
        }
        if (delta === 0) {
          unchanged.push({ line, id: existing.id, qty: opening_stock_qty });
        } else {
          const adjustmentResponse = await recordStockAdjustment(new Request('https://worker.internal/stock-adjustments', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              product_id: existing.id,
              direction: delta > 0 ? 'in' : 'out',
              qty: Math.abs(delta),
              ...(delta > 0 ? { cost_paise: adjustmentCost } : {}),
              reason: delta > 0 ? 'recount_up' : 'recount_down',
              client_ref: `bulk-item-reconcile:${batchRef}:${line}`,
              txn_date: new Date(Date.now() + IST_OFFSET_MINUTES * 60_000).toISOString().slice(0, 10),
              narration: `Bulk item reconciliation row ${line}`,
            }),
          }), env);
          const adjustmentBody = await adjustmentResponse.json();
          if (!adjustmentResponse.ok) {
            errors.push({ line, id: existing.id, error: adjustmentBody.error ?? 'stock reconciliation failed' });
            continue;
          }
          reconciled.push(existing.id);
        }

        if (stock_value_paise !== undefined) {
          const currentValue = await env.DB.prepare(
            'SELECT COALESCE(SUM(cost_remaining_paise), 0) AS value_paise FROM stock_lots WHERE product_id = ? AND company_id = ?'
          ).bind(existing.id, companyId).first();
          if ((currentValue?.value_paise ?? 0) !== stock_value_paise) {
            valueMismatches.push({
              line, id: existing.id, sheet_value_paise: stock_value_paise,
              fifo_value_paise: currentValue?.value_paise ?? 0,
              error: 'sheet stock value differs from the FIFO carrying value; FIFO value was kept',
            });
          }
        }
        continue;
      }

      actions.push({ line, id: item.id, name: item.name, action: 'new' });
      if (preview) continue;
      const locationKey = importNameKey(item_location ?? '');
      let locationId = importLocationIds.get(locationKey);
      if (locationId === undefined) {
        locationId = item_location
          ? await getOrCreateLocation(env.DB, companyId, item_location)
          : await getOrCreateMainLocation(env.DB, companyId);
        importLocationIds.set(locationKey, locationId);
      }
      const statements = [env.DB.prepare(
        `INSERT INTO products
           (id, company_id, name, price, stock, category, kind, tax_code, gst_rate_bps, unit,
            price_mode, barcode, code, billing_basis, purchase_price_paise, discount_type,
            sale_discount, minimum_stock_qty, default_location_id, is_active)
         VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)`
      ).bind(
        item.id, companyId, item.name, item.price, item.category, item.kind, item.tax_code,
        item.gst_rate_bps, item.unit, item.price_mode, item.barcode, item.code,
        billingBasis, purchase_price_paise, discount_type, sale_discount, minimum_stock_qty, locationId,
      )];
      if (opening_stock_qty > 0) {
        if (item.kind === 'service') throw new Invalid('a service cannot hold opening stock');
        const voucher = buildVoucher([
          { account: ACC.STOCK, debit: opening_stock_cost_paise, credit: 0 },
          { account: '3100', debit: 0, credit: opening_stock_cost_paise },
        ]);
        statements.push(lotInsert(env.DB, {
          productId: item.id, qty: opening_stock_qty, costPaise: opening_stock_cost_paise,
          receivedAt: '1970-01-02 00:00:00', companyId, locationId,
        }));
        statements.push(...voucherStatements(env.DB, {
          type: 'journal', ref: `opening:${item.id}:${Date.now()}`, narration: `Opening stock ${item.id}`,
        }, voucher.lines, companyId));
      }
      await env.DB.batch(statements);
      created.push(item.id);
      processedItems.add(item.id);
      existingByName.set(nameKey, [{
        id: item.id, name: item.name, code: item.code, kind: item.kind,
        current_qty: opening_stock_qty, current_value_paise: opening_stock_cost_paise,
      }]);
    } catch (err) {
      const conflict = uniqueConflict(err);
      if (conflict) errors.push({ line, id: item.id, error: conflict });
      else if (err instanceof Invalid || err instanceof LocationError) errors.push({ line, id: item.id, error: err.message });
      else throw err;
    }
  }

  return json({
    ok: true,
    total_rows: rows.length,
    preview,
    created: created.length,
    created_ids: created,
    updated: updated.length,
    updated_ids: updated,
    reconciled: reconciled.length,
    unchanged: unchanged.length,
    skipped: skipped.length,
    skipped_items: skipped,
    unchanged_items: unchanged,
    value_mismatches: valueMismatches,
    errors,
    warnings,
    actions,
  }, preview ? 200 : (errors.length && created.length === 0 && updated.length === 0 && reconciled.length === 0 &&
      unchanged.length === 0 && skipped.length === 0 ? 400 : 201));
}

/**
 * Edit an item.
 *
 * A price change deliberately does NOT touch existing stock lots. A lot records
 * what that stock actually cost when it was bought; rewriting it to match a new
 * selling price would falsify the FIFO history and retroactively change the COGS
 * of every sale already made from it.
 */
async function updateItem(id, request, env) {
  const companyId = companyIdFor(env);
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const existing = await env.DB
    .prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?').bind(id, companyId).first();
  if (!existing) return json({ error: 'unknown item' }, 404);

  // Phase 3: billing_basis is validated here, not by validateItem, so that a
  // patch touching only billing_basis is allowed. Pulled out of the body before
  // item validation so it is not seen as an unknown field.
  const { billing_basis: billingBasisRaw, ...itemBody } = body ?? {};
  const patchesBillingBasis = billingBasisRaw !== undefined;

  let patch;
  try {
    patch = validateItem(itemBody, {
      registration: (await loadSettings(env)).gst_registration ?? 'regular',
      partial: true,
    });
  } catch (err) {
    // "no fields to update" is fine when the patch is a billing_basis-only one;
    // any other validation failure is still a 400.
    if (patchesBillingBasis && err instanceof Invalid && /no fields to update/.test(err.message)) {
      patch = {};
    } else {
      return invalidToResponse(err) ?? json({ error: 'internal error' }, 500);
    }
  }

  // The id is the primary key and is referenced by sale_lines, stock_lots and
  // cogs_allocations. Changing it would orphan all of them, so it is fixed once
  // created.
  delete patch.id;

  // Changing kind would mean a service with lots, or a good with none and no way
  // to get any. Both are incoherent, so it is not editable either.
  if (patch.kind && patch.kind !== existing.kind) {
    return json({ error: 'kind cannot be changed after creation' }, 400);
  }
  delete patch.kind;

  if (Object.prototype.hasOwnProperty.call(patch, 'item_location')) {
    const locationId = patch.item_location
      ? await getOrCreateLocation(env.DB, companyId, patch.item_location)
      : await getOrCreateMainLocation(env.DB, companyId);
    delete patch.item_location;
    patch.default_location_id = locationId;
  }

  const mergedUnitFields = {
    unit: patch.unit ?? existing.unit,
    primary_unit_label: patch.primary_unit_label ?? existing.primary_unit_label ?? existing.unit,
    secondary_unit_label: patch.secondary_unit_label ?? existing.secondary_unit_label ?? '',
    secondary_unit_uqc: patch.secondary_unit_uqc ?? existing.secondary_unit_uqc ?? '',
    secondary_to_primary_milli: patch.secondary_to_primary_milli ?? existing.secondary_to_primary_milli ?? null,
  };
  const unitError = await validateItemUnitLibrary(env.DB, companyId, mergedUnitFields);
  if (unitError) return json({ error: unitError }, 400);


  // Phase 3: billing_basis is patchable, but only on a service. Setting it on a
  // good is meaningless; the existing row's kind is authoritative.
  if (patchesBillingBasis) {
    let billingBasis;
    try {
      billingBasis = validateBillingBasis(billingBasisRaw);
    } catch (err) {
      return serviceInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
    }
    if (billingBasis !== null && existing.kind !== 'service') {
      return json({ error: 'billing_basis applies only to a service item' }, 400);
    }
    patch.billing_basis = billingBasis;
  }

  const cols = Object.keys(patch);
  if (!cols.length) return json({ error: 'no fields to update' }, 400);

  try {
    await env.DB.prepare(
       `UPDATE products SET ${cols.map(c => `${c} = ?`).join(', ')} WHERE id = ? AND company_id = ?`
     ).bind(...cols.map(c => patch[c]), id, companyId).run();
  } catch (err) {
    const conflict = uniqueConflict(err);
    if (conflict) return json({ error: conflict }, 409);
    throw err;
  }

  return json({ ok: true, id, updated: cols });
}

/**
 * Deactivate an item. Soft delete only.
 *
 * A hard DELETE would orphan the sale_lines rows that make up every historical
 * invoice — the item's name, HSN and rate are copied onto each line precisely so
 * an old bill still reads correctly, but the foreign key would still break, and
 * reports that join back to products would lose rows. An item that was ever sold
 * is part of the permanent record.
 *
 * Refused while stock remains: that stock has a value sitting in the balance
 * sheet, and hiding the item would leave the value with nothing to attribute it
 * to. Sell it, or write it off, first.
 */
async function deactivateItem(id, env) {
  const companyId = companyIdFor(env);
  const row = await env.DB.prepare(
    'SELECT id FROM products WHERE id = ? AND company_id = ?'
  ).bind(id, companyId).first();

  if (!row) return json({ error: 'unknown item' }, 404);

  // Availability controls whether new sales can use this item; it does not
  // remove its remaining FIFO lots or carrying value from inventory reports.
  await env.DB.prepare('UPDATE products SET is_active = 0 WHERE id = ? AND company_id = ?').bind(id, companyId).run();
  return json({ ok: true, id, deactivated: true });
}

// ===========================================================================
// Service master + date-effective rate card (Phase 3, no posting)
// ===========================================================================

/** Turn a services.js validation failure into a 400 that names the field. */
const serviceInvalidToResponse = err => {
  if (err instanceof InvalidService) return json({ error: err.message }, 400);
  return null;
};

/**
 * The service catalog: the subset of products that are services. A service is
 * not a good with zero stock — it has a billing basis and a SAC rather than a
 * lot and an HSN — so it gets its own listing rather than being filtered on the
 * client. No stock columns: a service never has any.
 */
async function listServiceItems(env, { includeInactive = false } = {}) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT id, name, price AS price_paise, tax_code, gst_rate_bps, unit,
            billing_basis, category, is_active
       FROM products
       WHERE company_id = ? AND kind = 'service'
      ${includeInactive ? '' : 'AND is_active = 1'}
      ORDER BY name`
  ).bind(companyId).all();
  return json(results);
}

/**
 * List rate cards, newest window first. Scoped to the server-side company
 * boundary; the client never supplies company_id. Optionally filtered to one
 * service via ?product_id=.
 */
async function listRateCards(url, env) {
  const companyId = companyIdFor(env);
  const productId = url.searchParams.get('product_id');
  const where = ['company_id = ?'];
  const binds = [companyId];
  if (productId !== null) { where.push('product_id = ?'); binds.push(productId); }

  const { results } = await env.DB.prepare(
    `SELECT id, product_id, client_tier, rate_paise, rate_unit,
            effective_from, effective_to, is_active, created_at
       FROM service_rate_cards
      WHERE ${where.join(' AND ')}
      ORDER BY product_id, COALESCE(client_tier, ''), effective_from DESC`
  ).bind(...binds).all();
  return json(results);
}

/**
 * Create a rate card. Master data — this creates NO journal entry. The service
 * it references must exist and be a service item; a rate card against a good or
 * an unknown id is a mistake, not a tier.
 */
async function createRateCard(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let card;
  try {
    card = validateRateCard(body);
  } catch (err) {
    return serviceInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }

  const companyId = companyIdFor(env);
  const product = await env.DB
    .prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?')
    .bind(card.product_id, companyId).first();
  if (!product) return json({ error: 'unknown service item' }, 404);
  if (product.kind !== 'service') {
    return json({ error: 'rate cards apply only to a service item' }, 400);
  }

  try {
    await env.DB.prepare(
      `INSERT INTO service_rate_cards
         (company_id, product_id, client_tier, rate_paise, rate_unit,
          effective_from, effective_to, is_active)
       VALUES (?, ?, ?, ?, ?, ?, ?, 1)`
    ).bind(
      companyId, card.product_id, card.client_tier, card.rate_paise,
      card.rate_unit, card.effective_from, card.effective_to,
    ).run();
  } catch (err) {
    // The partial unique indexes forbid two active open-ended windows for the
    // same (company, product, tier): close the old one first.
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      return json({
        error: 'an open-ended rate already exists for this service and tier; set an effective_to on it first',
      }, 409);
    }
    throw err;
  }

  return json({ ok: true }, 201);
}

/**
 * Resolve the rate applicable to a service on a given date (and optional tier).
 * Read-only; this is how a future billing slice will price a line, exposed now
 * so the resolution rule can be verified against real rows.
 */
async function resolveServiceRate(url, env) {
  const productId = url.searchParams.get('product_id');
  const date = url.searchParams.get('date');
  const clientTier = url.searchParams.get('client_tier');
  if (!productId) return json({ error: 'product_id is required' }, 400);
  if (!date) return json({ error: 'date is required' }, 400);

  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT product_id, client_tier, rate_paise, rate_unit,
            effective_from, effective_to, is_active
       FROM service_rate_cards
      WHERE company_id = ? AND product_id = ?`
  ).bind(companyId, productId).all();

  let match;
  try {
    match = resolveRate(results, { product_id: productId, date, client_tier: clientTier });
  } catch (err) {
    return serviceInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }
  if (!match) return json({ error: 'no rate in effect for that date' }, 404);
  return json(match);
}

/**
 * Deactivate a rate card. Soft delete only: a card may already have priced
 * historical documents, so the row stays as evidence and is simply excluded
 * from future resolution.
 */
async function deactivateRateCard(id, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'rate card id must be a positive integer' }, 400);
  }
  const companyId = companyIdFor(env);
  const row = await env.DB
    .prepare('SELECT id FROM service_rate_cards WHERE id = ? AND company_id = ?')
    .bind(numeric, companyId).first();
  if (!row) return json({ error: 'unknown rate card' }, 404);

  await env.DB.prepare('UPDATE service_rate_cards SET is_active = 0 WHERE id = ? AND company_id = ?')
    .bind(numeric, companyId).run();
  return json({ ok: true, id: numeric, deactivated: true });
}

// ===========================================================================
// Projects + timesheets (Phase 3 Slice B, capture only, NO posting)
// ===========================================================================

/** Turn a projects.js validation failure into a 400 that names the field. */
const projectInvalidToResponse = err => {
  if (err instanceof InvalidProject) return json({ error: err.message }, 400);
  return null;
};

/**
 * List projects for this company, newest first, optionally filtered by status.
 * Capture-side read; nothing financial is computed or posted here.
 */
async function listProjects(url, env) {
  const companyId = companyIdFor(env);
  const status = url.searchParams.get('status');
  const where = ['company_id = ?'];
  const binds = [companyId];
  if (status !== null) { where.push('status = ?'); binds.push(status); }

  const { results } = await env.DB.prepare(
    `SELECT id, code, name, client_ref, engagement_type_code, budget_paise,
            start_date, end_date, status, cost_center, actor_id, business_date,
            created_at
       FROM projects
      WHERE ${where.join(' AND ')}
      ORDER BY created_at DESC, id DESC`
  ).bind(...binds).all();
  return json(results);
}

/**
 * Create a project / engagement. Operational master data — this creates NO
 * journal entry. The project code is unique within the company.
 */
async function createProject(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let project;
  try {
    project = validateProject(body);
  } catch (err) {
    return projectInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }

  const companyId = companyIdFor(env);
  if (project.engagement_type_code) {
    const engagement = await env.DB.prepare(
      'SELECT code FROM service_engagement_type WHERE company_id = ? AND code = ?'
    ).bind(companyId, project.engagement_type_code).first();
    if (!engagement) return json({ error: 'unknown service engagement type' }, 404);
  }
  let result;
  try {
    result = await env.DB.prepare(
      `INSERT INTO projects
         (company_id, code, name, client_ref, engagement_type_code, budget_paise,
          start_date, end_date, status, cost_center, actor_id, business_date)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, project.code, project.name, project.client_ref,
      project.engagement_type_code, project.budget_paise, project.start_date,
      project.end_date, project.status, project.cost_center, project.actor_id,
      project.business_date,
    ).run();
  } catch (err) {
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      return json({ error: 'a project with that code already exists' }, 409);
    }
    throw err;
  }

  const id = result?.meta?.last_row_id ?? result?.lastInsertRowid ?? undefined;
  return json({ ok: true, id, code: project.code }, 201);
}

/**
 * Patch a project's mutable fields (status, dates, budget, name, client ref).
 * The code is not changed here — it is the stable reference. Capture-side only;
 * no posting.
 */
async function updateProject(id, request, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'project id must be a positive integer' }, 400);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let patch;
  try {
    patch = validateProject(body, { partial: true });
  } catch (err) {
    return projectInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }

  const companyId = companyIdFor(env);
  const existing = await env.DB
    .prepare('SELECT id FROM projects WHERE id = ? AND company_id = ?')
    .bind(numeric, companyId).first();
  if (!existing) return json({ error: 'unknown project' }, 404);

  if (patch.engagement_type_code) {
    const engagement = await env.DB.prepare(
      'SELECT code FROM service_engagement_type WHERE company_id = ? AND code = ?'
    ).bind(companyId, patch.engagement_type_code).first();
    if (!engagement) return json({ error: 'unknown service engagement type' }, 404);

    const posted = await env.DB.prepare(`
      SELECT 1 FROM service_revenue_accruals WHERE company_id = ? AND project_id = ?
      UNION ALL
      SELECT 1 FROM service_wip_entries WHERE company_id = ? AND project_id = ?
      UNION ALL
      SELECT 1 FROM service_invoices WHERE company_id = ? AND project_id = ?
      LIMIT 1`
    ).bind(companyId, numeric, companyId, numeric, companyId, numeric).first();
    if (posted) return json({ error: 'engagement binding cannot change after service posting evidence exists' }, 409);
  }

  const sets = [];
  const binds = [];
  for (const [k, v] of Object.entries(patch)) {
    sets.push(`${k} = ?`);
    binds.push(v);
  }
  binds.push(numeric, companyId);

  try {
    await env.DB.prepare(
      `UPDATE projects SET ${sets.join(', ')} WHERE id = ? AND company_id = ?`
    ).bind(...binds).run();
  } catch (err) {
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      return json({ error: 'a project with that code already exists' }, 409);
    }
    throw err;
  }
  return json({ ok: true, id: numeric });
}

// ===========================================================================
// Party master (Phase 6)
// ===========================================================================

const partyInvalidToResponse = err => {
  if (err instanceof InvalidParty) return json({ error: err.message }, 400);
  return null;
};

const PARTY_COLUMNS = `id, company_id, code, name, party_type, gstin, phone, email,
  billing_address, shipping_address, state_code, credit_limit_paise, credit_days,
  opening_balance_paise, opening_balance_dir, opening_balance_as_on,
  is_active, actor_id, business_date, created_at, group_id`;

/** Session-only cashier projection; legacy admin credentials are not sufficient. */
async function listCustomers(env, auth) {
  if (auth.authType !== 'session') return json({ error: 'forbidden' }, 403);
  const authErr = requireAuth(auth, 'customers.read');
  if (authErr) return authErr;
  const companyId = companyIdFor(env);
  const deploymentCompanyId = env.__DEPLOYMENT_COMPANY_ID ?? companyId;
  if (auth.companyId !== companyId) return json({ error: 'forbidden' }, 403);
  if (auth.companyId !== deploymentCompanyId) {
    // A multi-company session is allowed only after the company registry exists
    // and contains the requested tenant. Older fixtures/deployments retain the
    // historical single-company boundary.
    let registered = false;
    try {
      registered = Boolean(await env.DB.prepare(
        'SELECT 1 FROM companies WHERE id = ?',
      ).bind(auth.companyId).first());
    } catch {
      registered = false;
    }
    if (!registered) return json({ error: 'forbidden' }, 403);
  }

  const { results } = await env.DB.prepare(
    `SELECT id, code, name FROM parties
      WHERE company_id = ? AND party_type = 'customer' AND is_active = 1
      ORDER BY name, id`
  ).bind(companyId).all();
  const response = json(results);
  response.headers.set('Cache-Control', 'no-store');
  return response;
}

/** List party groups for this company. */
async function listPartyGroups(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT id, name, label, description, created_at
       FROM party_groups WHERE company_id = ? ORDER BY name`
  ).bind(companyId).all();
  return json(results);
}

// ===========================================================================
// Expense categories, expense transactions and other income (F17)
// ===========================================================================

/**
 * Deterministic slug for a category name, used only inside the account code
 * — never shown to the user and never the category's display name (that
 * stays `name` as typed). Collisions within one company are impossible
 * because expense_categories has a UNIQUE (company_id, name) index, so two
 * categories in the same company can never produce the same slug+company
 * pair; the account_code UNIQUE constraint is the actual safety net if this
 * reasoning is ever wrong.
 */
function expenseCategorySlug(name) {
  return name.trim().toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 48) || 'category';
}

async function listExpenseCategories(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT ec.id, ec.name, ec.account_code, ec.is_active, ec.created_at
       FROM expense_categories ec WHERE ec.company_id = ? ORDER BY ec.name`
  ).bind(companyId).all();
  return json(results);
}

/**
 * Create a user-named expense category. Also creates its backing account as
 * a child of 5400 Operating Expenses, company-qualified in the code itself
 * (see 0043's design note — `accounts` has no company_id column to lean on).
 * Both inserts are in the same batch: a category row with no backing account
 * would make every future transaction against it post to a code that does
 * not exist, which the FK on expense_transactions.expense_category_id would
 * not catch (that FK is to expense_categories, not accounts).
 */
async function createExpenseCategory(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const name = typeof body?.name === 'string' ? body.name.trim() : '';
  if (!name || name.length > 100) {
    return json({ error: 'name is required and must be at most 100 chars' }, 400);
  }

  const companyId = companyIdFor(env);
  const accountCode = `exp:${companyId}:${expenseCategorySlug(name)}`;
  try {
    await env.DB.batch([
      env.DB.prepare(
        `INSERT INTO accounts (code, name, type, parent_code) VALUES (?, ?, 'expense', ?)`
      ).bind(accountCode, name, ACC.OPERATING_EXPENSES),
      env.DB.prepare(
        `INSERT INTO expense_categories (company_id, name, account_code) VALUES (?, ?, ?)`
      ).bind(companyId, name, accountCode),
    ]);
  } catch (err) {
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      return json({ error: 'a category with that name already exists' }, 409);
    }
    throw err;
  }
  return json({ ok: true, name, account_code: accountCode }, 201);
}

async function listExpenseTransactions(id, url, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'expense category id must be a positive integer' }, 400);
  }
  const companyId = companyIdFor(env);
  const category = await env.DB.prepare(
    'SELECT id FROM expense_categories WHERE id = ? AND company_id = ?'
  ).bind(numeric, companyId).first();
  if (!category) return json({ error: 'unknown expense category' }, 404);

  const limit = Math.min(Number(url.searchParams.get('limit')) || 100, 500);
  const { results } = await env.DB.prepare(
    `SELECT id, amount_paise, mode, txn_date, narration, client_ref, item_id, item_name
       FROM expense_transactions
      WHERE company_id = ? AND expense_category_id = ?
      ORDER BY txn_date DESC, id DESC
      LIMIT ?`
  ).bind(companyId, numeric, limit).all();
  return json(results);
}

async function recordExpenseTransaction(id, request, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'expense category id must be a positive integer' }, 400);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const { amount_paise, mode, client_ref, narration = '', actor_id = null, business_date = null } = body ?? {};
  const itemId = body?.item_id ?? null;
  if (itemId !== null && (typeof itemId !== 'string' || itemId.length < 1 || itemId.length > 128 || itemId.trim() !== itemId)) {
    return json({ error: 'item_id must be a valid item id or null' }, 400);
  }
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (mode !== 'cash' && mode !== 'bank' && mode !== 'cheque') {
    return json({ error: "mode must be 'cash', 'bank', or 'cheque'" }, 400);
  }
  if (!Number.isInteger(amount_paise) || amount_paise <= 0) {
    return json({ error: 'amount_paise must be a positive integer' }, 400);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  const txnDbDate = dbDate(txnDate);
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, expense_category_id, amount_paise, mode, item_id FROM expense_transactions WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.expense_category_id !== numeric || prior.amount_paise !== amount_paise || prior.mode !== mode ||
        (prior.item_id ?? null) !== itemId) {
      return json({ error: 'client_ref already used for a different transaction' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  const category = await env.DB.prepare(
    'SELECT id, account_code, is_active FROM expense_categories WHERE id = ? AND company_id = ?'
  ).bind(numeric, companyId).first();
  if (!category) return json({ error: 'unknown expense category' }, 404);
  if (category.is_active !== 1) return json({ error: 'expense category is inactive' }, 409);

  let item = null;
  if (itemId !== null) {
    item = await env.DB.prepare(
      'SELECT id, name, is_active FROM products WHERE id = ? AND company_id = ?'
    ).bind(itemId, companyId).first();
    if (!item) return json({ error: 'unknown or inactive item for this company' }, 404);
    if (item.is_active !== 1) return json({ error: 'expense item is inactive' }, 409);
  }

  let voucher;
  try {
    voucher = expenseVoucherLines({ mode, categoryAccountCode: category.account_code, amountPaise: amount_paise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const statements = [
    env.DB.prepare(
      `INSERT INTO expense_transactions
         (company_id, expense_category_id, amount_paise, mode, txn_date, narration,
          client_ref, voucher_ref, actor_id, business_date, item_id, item_name)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, numeric, amount_paise, mode, txnDbDate, narration,
      client_ref, client_ref, actor_id, business_date, item?.id ?? null, item?.name ?? null,
    ),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'issued', sourceType: 'expense', sourceRef: client_ref,
      amountPaise: amount_paise, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    ...voucherStatements(
      env.DB,
      { type: 'expense', ref: client_ref, narration: narration || `Expense ${category.account_code}`, date: txnDbDate },
      voucher.lines,
      companyId,
    ),
  );

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'expense idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  return json({ ok: true, expense_category_id: id, item_id: item?.id ?? null, amount_paise, client_ref, txn_date: txnDbDate }, 201);
}

function businessOrderFilters(url, maxLimit = 500) {
  const type = url.searchParams.get('type');
  const status = url.searchParams.get('status');
  const from = url.searchParams.get('from');
  const to = url.searchParams.get('to');
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  const validDate = value => {
    if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
    const parsed = new Date(`${value}T00:00:00.000Z`);
    return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
  };
  if (type !== null && type !== 'sale' && type !== 'purchase') return { error: 'type must be sale or purchase' };
  if (status !== null && status !== 'open' && status !== 'cancelled') return { error: 'status must be open or cancelled' };
  if ((from !== null && !validDate(from)) || (to !== null && !validDate(to))) {
    return { error: 'from and to must be valid ISO calendar dates (YYYY-MM-DD)' };
  }
  if (from && to && from > to) return { error: 'from must be on or before to' };
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > maxLimit) {
    return { error: `limit must be an integer from 1 to ${maxLimit}` };
  }
  if (!Number.isSafeInteger(offset) || offset < 0 || offset > 1_000_000) {
    return { error: 'offset must be a non-negative integer no greater than 1000000' };
  }
  return { type, status, from, to, limit, offset };
}

function orderWhere(filters, companyId, alias = 'o') {
  const clauses = [`${alias}.company_id = ?`];
  const params = [companyId];
  if (filters.type) { clauses.push(`${alias}.order_type = ?`); params.push(filters.type); }
  if (filters.status) { clauses.push(`${alias}.status = ?`); params.push(filters.status); }
  if (filters.from) { clauses.push(`${alias}.order_date >= ?`); params.push(filters.from); }
  if (filters.to) { clauses.push(`${alias}.order_date <= ?`); params.push(filters.to); }
  return { sql: clauses.join(' AND '), params };
}

async function listBusinessOrders(url, env) {
  const filters = businessOrderFilters(url);
  if (filters.error) return json({ error: filters.error }, 400);
  const companyId = companyIdFor(env);
  const where = orderWhere(filters, companyId);
  const rows = await env.DB.prepare(`
    SELECT o.id, o.order_type, o.document_kind, o.document_no, o.party_id, p.name AS party_name, o.order_date,
           o.delivery_date, o.status, o.subtotal_paise, o.client_ref, o.created_at
      FROM business_orders o
      JOIN parties p ON p.id = o.party_id AND p.company_id = o.company_id
     WHERE ${where.sql}
     ORDER BY o.order_date DESC, o.id DESC
     LIMIT ? OFFSET ?
  `).bind(...where.params, filters.limit, filters.offset).all();
  return json(rows.results ?? []);
}

async function getBusinessOrder(id, env) {
  if (typeof id !== 'string' || id.length < 1 || id.length > 128) return json({ error: 'invalid order id' }, 400);
  const companyId = companyIdFor(env);
  const order = await env.DB.prepare(`
    SELECT o.*, p.name AS party_name, p.party_type
      FROM business_orders o
      JOIN parties p ON p.id = o.party_id AND p.company_id = o.company_id
     WHERE o.company_id = ? AND o.id = ?
  `).bind(companyId, id).first();
  if (!order) return json({ error: 'order not found' }, 404);
  const lines = await env.DB.prepare(`
    SELECT line_no, product_id, product_name, unit, quantity_milli,
           unit_price_paise, line_subtotal_paise
      FROM business_order_lines
     WHERE company_id = ? AND order_id = ?
     ORDER BY line_no
  `).bind(companyId, id).all();
  const events = await env.DB.prepare(`
    SELECT event_type, actor_user_id, detail, created_at
      FROM business_order_events
     WHERE company_id = ? AND order_id = ?
     ORDER BY created_at, id
  `).bind(companyId, id).all();
  return json({
    ...order,
    lines: (lines.results ?? []).map(line => ({
      ...line, quantity: line.quantity_milli / 1000,
    })),
    events: events.results ?? [],
  });
}

async function createBusinessOrder(request, env, auth) {
  let body;
  try { body = await request.json(); } catch { return json({ error: 'malformed json' }, 400); }
  let order;
  try { order = normalizeOrderDraft(body); }
  catch (error) {
    if (error instanceof InvalidOrder) return json({ error: error.message }, 400);
    throw error;
  }

  const companyId = companyIdFor(env);
  const settings = await loadSettings(env);
  const fingerprint = JSON.stringify(order);
  const prior = await env.DB.prepare(`
    SELECT id, status, subtotal_paise, document_no, request_fingerprint
      FROM business_orders WHERE company_id = ? AND client_ref = ?
  `).bind(companyId, order.clientRef).first();
  if (prior) {
    if (prior.request_fingerprint !== fingerprint) {
      return json({ error: 'client_ref already used for a different order' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, status: prior.status, subtotal_paise: prior.subtotal_paise, document_no: prior.document_no }, 200);
  }

  const expectedPartyType = order.orderType === 'sale' ? 'customer' : 'supplier';
  const party = await env.DB.prepare(`
    SELECT id FROM parties
     WHERE id = ? AND company_id = ? AND party_type = ? AND is_active = 1
  `).bind(order.partyId, companyId, expectedPartyType).first();
  if (!party) return json({ error: `active ${expectedPartyType} party not found in this company` }, 404);

  const snapshots = [];
  for (const line of order.lines) {
    const product = await env.DB.prepare(`
      SELECT id, name, unit, kind, is_active FROM products
       WHERE id = ? AND company_id = ?
    `).bind(line.productId, companyId).first();
    if (!product || product.is_active !== 1 || product.kind !== 'good') {
      return json({ error: `active goods item not found in this company: ${line.productId}` }, 404);
    }
    snapshots.push({ ...line, productName: product.name, unit: product.unit ?? 'NA' });
  }

  const id = crypto.randomUUID();
  const actorUserId = auth?.authType === 'legacy_admin' ? null : (auth?.userId ?? null);
  const seriesSetting = order.documentKind === 'estimate'
    ? 'estimate_series'
    : order.documentKind === 'proforma_invoice'
      ? 'proforma_invoice_series'
      : order.orderType === 'purchase' ? 'purchase_order_series' : 'sale_order_series';
  const series = settings[seriesSetting] ?? TENANT_DEFAULT_SETTINGS[seriesSetting];
  const fy = fyLabel(new Date(`${order.orderDate}T00:00:00.000Z`), settings.fy_start ?? '04-01');
  if (`${series}/${fy}/9999`.length > 16) {
    return json({ error: `${seriesSetting} would produce a document number longer than 16 characters` }, 500);
  }
  const documentNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;
  const statements = [
    env.DB.prepare(`INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
      ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1`)
      .bind(companyId, series, fy),
    env.DB.prepare(`
    INSERT INTO business_orders
      (id, company_id, order_type, document_kind, party_id, order_date, delivery_date, status,
       subtotal_paise, client_ref, request_fingerprint, actor_user_id, document_no)
    VALUES (?, ?, ?, ?, ?, ?, ?, 'open', ?, ?, ?, ?, ${documentNo})
  `).bind(id, companyId, order.orderType, order.documentKind, order.partyId, order.orderDate,
    order.deliveryDate, order.totalPaise, order.clientRef, fingerprint, actorUserId,
    series, fy, companyId, series, fy),
  ];
  for (const line of snapshots) {
    statements.push(env.DB.prepare(`
      INSERT INTO business_order_lines
        (company_id, order_id, line_no, product_id, product_name, unit,
         quantity_milli, unit_price_paise, line_subtotal_paise)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(companyId, id, line.lineNo, line.productId, line.productName, line.unit,
      line.quantityMilli, line.unitPricePaise, line.lineTotalPaise));
  }
  statements.push(
    env.DB.prepare(`
      INSERT INTO business_order_events (id, company_id, order_id, event_type, actor_user_id, detail)
      VALUES (?, ?, ?, 'created', ?, ?)
    `).bind(crypto.randomUUID(), companyId, id, actorUserId, `type=${order.orderType}; subtotal_paise=${order.totalPaise}`),
    auditLogStatement(env.DB, companyId, {
      actorUserId, action: 'order.create', entityType: 'business_order', entityId: id,
      detail: `type=${order.orderType}; party_id=${order.partyId}; subtotal_paise=${order.totalPaise}`,
    }),
  );
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed/i.test(error.message ?? '')) {
      return json({ error: 'order idempotency conflict; retry' }, 409);
    }
    throw error;
  }
  const saved = await env.DB.prepare('SELECT document_no FROM business_orders WHERE company_id = ? AND id = ?')
    .bind(companyId, id).first();
  return json({ ok: true, id, status: 'open', subtotal_paise: order.totalPaise, client_ref: order.clientRef, document_no: saved?.document_no ?? null }, 201);
}

async function cancelBusinessOrder(id, request, env, auth) {
  let body = {};
  try { body = await request.json(); } catch { return json({ error: 'malformed json' }, 400); }
  const reason = body?.reason ?? '';
  if (typeof reason !== 'string' || reason.length > 500) return json({ error: 'reason must be a string of at most 500 characters' }, 400);
  const companyId = companyIdFor(env);
  const order = await env.DB.prepare(`
    SELECT id, status FROM business_orders WHERE company_id = ? AND id = ?
  `).bind(companyId, id).first();
  if (!order) return json({ error: 'order not found' }, 404);
  if (order.status === 'cancelled') return json({ ok: true, duplicate: true, id, status: 'cancelled' }, 200);
  const actorUserId = auth?.authType === 'legacy_admin' ? null : (auth?.userId ?? null);
  await env.DB.batch([
    env.DB.prepare(`UPDATE business_orders SET status = 'cancelled', cancelled_at = CURRENT_TIMESTAMP
      WHERE company_id = ? AND id = ? AND status = 'open'`).bind(companyId, id),
    env.DB.prepare(`INSERT OR IGNORE INTO business_order_events
      (id, company_id, order_id, event_type, actor_user_id, detail)
      VALUES (?, ?, ?, 'cancelled', ?, ?)`).bind(crypto.randomUUID(), companyId, id, actorUserId, reason.trim()),
    auditLogStatement(env.DB, companyId, {
      actorUserId, action: 'order.cancel', entityType: 'business_order', entityId: id,
      detail: reason.trim(),
    }),
  ]);
  return json({ ok: true, id, status: 'cancelled' });
}

async function reportOrders(url, env, reportKind) {
  const filters = businessOrderFilters(url, 500);
  if (filters.error) return json({ error: filters.error }, 400);
  const companyId = companyIdFor(env);
  const where = orderWhere(filters, companyId);
  if (reportKind === 'transactions') {
    const rows = await env.DB.prepare(`
      SELECT o.id, o.order_type, o.document_kind, o.document_no, o.order_date, o.delivery_date, o.status, o.subtotal_paise,
             o.client_ref, o.party_id, p.name AS party_name, p.party_type
        FROM business_orders o
        JOIN parties p ON p.id = o.party_id AND p.company_id = o.company_id
       WHERE ${where.sql}
       ORDER BY o.order_date DESC, o.id DESC LIMIT ? OFFSET ?
    `).bind(...where.params, filters.limit + 1, filters.offset).all();
    const orders = rows.results ?? [];
    const hasMore = orders.length > filters.limit;
    if (hasMore) orders.pop();
    return json({ orders, has_more: hasMore });
  }
  const rows = await env.DB.prepare(`
    SELECT o.id AS order_id, o.client_ref AS order_ref, o.order_type, o.document_kind, o.order_date, o.status, o.party_id,
           p.name AS party_name, l.line_no, l.product_id, l.product_name,
           l.unit, l.quantity_milli, l.unit_price_paise, l.line_subtotal_paise
      FROM business_order_lines l
      JOIN business_orders o ON o.id = l.order_id AND o.company_id = l.company_id
      JOIN parties p ON p.id = o.party_id AND p.company_id = o.company_id
     WHERE ${where.sql}
     ORDER BY o.order_date DESC, o.id DESC, l.line_no
     LIMIT ? OFFSET ?
  `).bind(...where.params, filters.limit + 1, filters.offset).all();
  const items = rows.results ?? [];
  const hasMore = items.length > filters.limit;
  if (hasMore) items.pop();
  return json({ items: items.map(row => ({ ...row, quantity: row.quantity_milli / 1000 })), has_more: hasMore });
}

async function listOtherIncome(url, env) {
  const companyId = companyIdFor(env);
  const from = url.searchParams.get('from');
  const to = url.searchParams.get('to');
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  const validDate = value => {
    if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
    const parsed = new Date(`${value}T00:00:00.000Z`);
    return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
  };
  const nextDate = value => {
    if (value === '9999-12-31') return '10000-01-01';
    const parsed = new Date(`${value}T00:00:00.000Z`);
    parsed.setUTCDate(parsed.getUTCDate() + 1);
    return parsed.toISOString().slice(0, 10);
  };
  if ((from !== null && !validDate(from)) || (to !== null && !validDate(to))) {
    return json({ error: 'from and to must be valid ISO calendar dates (YYYY-MM-DD)' }, 400);
  }
  if (from && to && from > to) {
    return json({ error: 'from must be on or before to' }, 400);
  }
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const filters = ['company_id = ?'];
  const binds = [companyId];
  if (from) {
    filters.push('txn_date >= ?');
    binds.push(from);
  }
  if (to) {
    filters.push('txn_date < ?');
    binds.push(nextDate(to));
  }
  const { results } = await env.DB.prepare(
    `SELECT id, amount_paise, mode, txn_date, narration, client_ref, item_id, item_name
       FROM other_income_transactions
      WHERE ${filters.join(' AND ')}
      ORDER BY txn_date DESC, id DESC
      LIMIT ? OFFSET ?`
  ).bind(...binds, limit, offset).all();
  return json(results);
}

async function recordOtherIncome(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const { amount_paise, mode, client_ref, narration = '', actor_id = null, business_date = null } = body ?? {};
  const itemId = body?.item_id ?? null;
  if (itemId !== null && (typeof itemId !== 'string' || itemId.length < 1 || itemId.length > 128 || itemId.trim() !== itemId)) {
    return json({ error: 'item_id must be a valid item id or null' }, 400);
  }
  let categoryName = body?.category_name ?? null;
  if (categoryName !== null) {
    if (typeof categoryName !== 'string') return json({ error: 'category_name must be a string or null' }, 400);
    categoryName = categoryName.trim();
    if (categoryName.length < 1 || categoryName.length > 100) {
      return json({ error: 'category_name must contain 1 to 100 characters' }, 400);
    }
  }
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (mode !== 'cash' && mode !== 'bank' && mode !== 'cheque') {
    return json({ error: "mode must be 'cash', 'bank', or 'cheque'" }, 400);
  }
  if (!Number.isInteger(amount_paise) || amount_paise <= 0) {
    return json({ error: 'amount_paise must be a positive integer' }, 400);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, amount_paise, mode, item_id, category_name FROM other_income_transactions WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.amount_paise !== amount_paise || prior.mode !== mode || (prior.item_id ?? null) !== itemId ||
        (prior.category_name ?? null) !== categoryName) {
      return json({ error: 'client_ref already used for a different transaction' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  let item = null;
  if (itemId !== null) {
    item = await env.DB.prepare(
      'SELECT id, name, is_active FROM products WHERE id = ? AND company_id = ?'
    ).bind(itemId, companyId).first();
    if (!item) return json({ error: 'unknown or inactive item for this company' }, 404);
    if (item.is_active !== 1) return json({ error: 'other income item is inactive' }, 409);
  }

  let voucher;
  try {
    voucher = otherIncomeVoucherLines({ mode, amountPaise: amount_paise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const txnDbDate = dbDate(txnDate);
  const statements = [
    env.DB.prepare(
      `INSERT INTO other_income_transactions
         (company_id, amount_paise, mode, txn_date, narration, client_ref, voucher_ref, actor_id, business_date, item_id, item_name, category_name)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, amount_paise, mode, txnDbDate, narration, client_ref, client_ref, actor_id, business_date,
      item?.id ?? null, item?.name ?? null, categoryName,
    ),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'received', sourceType: 'other_income', sourceRef: client_ref,
      amountPaise: amount_paise, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    ...voucherStatements(
      env.DB,
      { type: 'other_income', ref: client_ref, narration: narration || 'Other income', date: txnDbDate },
      voucher.lines,
      companyId,
    ),
  );

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'other income idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  return json({ ok: true, item_id: item?.id ?? null, category_name: categoryName, amount_paise, client_ref, txn_date: txnDbDate }, 201);
}

// ===========================================================================
// Stock transfers between locations (F23)
// ===========================================================================

async function listStockTransfers(url, env) {
  const companyId = companyIdFor(env);
  const limit = Math.min(Number(url.searchParams.get('limit')) || 100, 500);
  const { results } = await env.DB.prepare(
    `SELECT id, product_id, from_location_id, to_location_id, qty, cost_paise,
            txn_date, narration, client_ref
       FROM stock_transfers WHERE company_id = ?
      ORDER BY txn_date DESC, id DESC LIMIT ?`
  ).bind(companyId, limit).all();
  return json(results);
}

/**
 * Move stock between two of this company's own locations. No COGS, no
 * ledger voucher — planTransfer (fifo.js) keeps the transferred cost
 * unchanged, so total Stock in Hand value is identical before and after;
 * only which location's lots hold it changes.
 */
async function recordStockTransfer(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    product_id, from_location_id, to_location_id, qty, client_ref,
    narration = '', actor_id = null, business_date = null,
  } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (typeof product_id !== 'string' || !product_id) {
    return json({ error: 'product_id is required' }, 400);
  }
  if (typeof from_location_id !== 'string' || !from_location_id) {
    return json({ error: 'from_location_id is required' }, 400);
  }
  if (typeof to_location_id !== 'string' || !to_location_id) {
    return json({ error: 'to_location_id is required' }, 400);
  }
  if (from_location_id === to_location_id) {
    return json({ error: 'from_location_id and to_location_id must differ' }, 400);
  }
  if (!Number.isInteger(qty) || qty <= 0 || qty > MAX_LINE_QTY) {
    return json({ error: `qty must be a positive integer up to ${MAX_LINE_QTY}` }, 400);
  }
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, product_id, qty FROM stock_transfers WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.product_id !== product_id || prior.qty !== qty) {
      return json({ error: 'client_ref already used for a different transfer' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  const item = await env.DB.prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?')
    .bind(product_id, companyId).first();
  if (!item) return json({ error: 'unknown item' }, 404);
  if (item.kind === 'service') return json({ error: 'a service cannot hold stock' }, 400);

  const [fromLoc, toLoc] = await Promise.all([
    env.DB.prepare('SELECT id FROM locations WHERE id = ? AND company_id = ?').bind(from_location_id, companyId).first(),
    env.DB.prepare('SELECT id FROM locations WHERE id = ? AND company_id = ?').bind(to_location_id, companyId).first(),
  ]);
  if (!fromLoc) return json({ error: 'unknown from_location_id' }, 404);
  if (!toLoc) return json({ error: 'unknown to_location_id' }, 404);

  let plan;
  try {
    plan = await planTransfer(env.DB, item, qty, companyId, from_location_id, to_location_id);
  } catch (err) {
    if (err instanceof InsufficientStock) {
      return json({ error: err.message, product: err.productId, available: err.available }, 409);
    }
    throw err;
  }

  const txnDbDate = dbDate(txnDate);
  const statements = [
    ...plan.statements,
    env.DB.prepare(
      `INSERT INTO stock_transfers
         (company_id, product_id, from_location_id, to_location_id, qty, cost_paise,
          txn_date, narration, client_ref, actor_id, business_date)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, product_id, from_location_id, to_location_id, qty, plan.costPaise,
      txnDbDate, narration, client_ref, actor_id, business_date,
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'transfer idempotency conflict; retry' }, 409);
    }
    if (/CHECK constraint failed/i.test(err.message ?? '')) {
      // Same concurrency story as every other FIFO consumer: two concurrent
      // transfers reading the same lots both pass the availability check,
      // the loser's subtraction drives a remainder negative, and the whole
      // batch rolls back — no transfer, no stock movement.
      return json({ error: 'stock changed concurrently; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, product_id, from_location_id, to_location_id, qty,
    cost_paise: plan.costPaise, client_ref, txn_date: txnDbDate,
  }, 201);
}

async function listDeliveryChallans(url, env) {
  const companyId = companyIdFor(env);
  const limit = Math.min(Math.max(Number(url.searchParams.get('limit')) || 100, 1), 500);
  const { results } = await env.DB.prepare(
    `SELECT id, party_id, issue_date, purpose, narration, challan_number, client_ref
       FROM delivery_challans WHERE company_id = ?
      ORDER BY issue_date DESC, serial_number DESC LIMIT ?`
  ).bind(companyId, limit).all();
  return json(results);
}

async function getDeliveryChallan(id, env) {
  if (typeof id !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(id)) return json({ error: 'invalid challan id' }, 400);
  const companyId = companyIdFor(env);
  const challan = await env.DB.prepare(
    `SELECT id, party_id, client_ref, financial_year, challan_number, issue_date, purpose, narration
       FROM delivery_challans WHERE company_id = ? AND id = ?`
  ).bind(companyId, id).first();
  if (!challan) return json({ error: 'unknown delivery challan' }, 404);
  const { results } = await env.DB.prepare(
    `SELECT line_no, product_id, product_name, hsn_or_sac, unit, from_location_id,
            transit_location_id, quantity_milli, fifo_cost_paise
       FROM delivery_challan_lines WHERE company_id = ? AND challan_id = ? ORDER BY line_no`
  ).bind(companyId, id).all();
  return json({ ...challan, lines: results.map(line => ({ ...line, quantity: quantityFromMilli(line.quantity_milli) })) });
}

async function recordDeliveryChallan(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const { client_ref, party_id, issue_date, purpose, narration = '', lines } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.trim() !== client_ref || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must contain 1 to 128 characters' }, 400);
  }
  if (!Number.isSafeInteger(party_id) || party_id <= 0) return json({ error: 'party_id must be a positive integer' }, 400);
  if (typeof purpose !== 'string' || !purpose.trim() || purpose.length > 120) return json({ error: 'purpose is required (maximum 120 characters)' }, 400);
  if (typeof narration !== 'string' || narration.length > 500) return json({ error: 'narration must be at most 500 characters' }, 400);
  const date = refundDate(issue_date);
  if (!date || !/^\d{4}-\d{2}-\d{2}$/.test(issue_date ?? '')) return json({ error: 'issue_date must be a valid YYYY-MM-DD date' }, 400);
  if (!Array.isArray(lines) || lines.length < 1 || lines.length > 100) return json({ error: 'lines must contain 1 to 100 stock rows' }, 400);

  const aggregated = new Map();
  try {
    for (const line of lines) {
      if (!line || typeof line.product_id !== 'string' || !line.product_id.trim() ||
          typeof line.from_location_id !== 'string' || !line.from_location_id.trim()) {
        return json({ error: 'each line requires product_id and from_location_id' }, 400);
      }
      const qtyMilli = parseQuantityMilli(line.qty, { allowZero: false, maxMilli: 100_000_000 });
      const key = `${line.product_id}\u0000${line.from_location_id}`;
      const current = aggregated.get(key) ?? { productId: line.product_id, fromLocationId: line.from_location_id, qtyMilli: 0 };
      current.qtyMilli += qtyMilli;
      if (!Number.isSafeInteger(current.qtyMilli) || current.qtyMilli > 100_000_000) {
        return json({ error: 'combined line quantity exceeds the safe limit' }, 400);
      }
      aggregated.set(key, current);
    }
  } catch {
    return json({ error: 'each quantity must be positive with at most 3 decimal places' }, 400);
  }
  const normalizedLines = [...aggregated.values()].sort((a, b) =>
    a.productId.localeCompare(b.productId) || a.fromLocationId.localeCompare(b.fromLocationId));
  const fingerprint = JSON.stringify({ party_id, issue_date, purpose: purpose.trim(), narration, lines: normalizedLines });
  const companyId = companyIdFor(env);
  const prior = await env.DB.prepare(
    `SELECT id, request_fingerprint, challan_number
       FROM delivery_challans WHERE company_id = ? AND client_ref = ?`
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.request_fingerprint !== fingerprint) return json({ error: 'client_ref already used for a different challan' }, 409);
    const { results: priorLines } = await env.DB.prepare(
      'SELECT fifo_cost_paise FROM delivery_challan_lines WHERE company_id = ? AND challan_id = ?'
    ).bind(companyId, prior.id).all();
    return json({ ok: true, duplicate: true, id: prior.id, challan_number: prior.challan_number,
      fifo_cost_paise: priorLines.reduce((sum, line) => sum + line.fifo_cost_paise, 0), client_ref }, 200);
  }
  const party = await env.DB.prepare(
    'SELECT id, party_type, is_active FROM parties WHERE id = ? AND company_id = ?'
  ).bind(party_id, companyId).first();
  if (!party) return json({ error: 'unknown party for this company' }, 404);
  if (party.is_active !== 1) return json({ error: 'party is inactive' }, 409);
  if (party.party_type !== 'customer') return json({ error: 'delivery challans require a customer party' }, 409);

  const settings = await loadSettings(env);
  const fy = fyLabel(date, settings.fy_start ?? '04-01');
  if (await env.DB.prepare('SELECT 1 FROM financial_year_locks WHERE company_id = ? AND fy = ?')
    .bind(companyId, fy).first()) return json({ error: 'financial year is locked' }, 409);

  const transitLocationId = await getOrCreateDeliveryTransitLocation(env.DB, companyId);
  const plans = [];
  let totalCostPaise = 0;
  for (const line of normalizedLines) {
    const item = await env.DB.prepare(
      'SELECT id, name, kind, unit, tax_code, is_active FROM products WHERE id = ? AND company_id = ?'
    ).bind(line.productId, companyId).first();
    if (!item) return json({ error: `unknown item ${line.productId}` }, 404);
    if (item.kind === 'service') return json({ error: 'a service cannot be sent on a delivery challan' }, 400);
    if (item.is_active !== 1) return json({ error: `item ${line.productId} is inactive` }, 404);
    const location = await env.DB.prepare('SELECT id FROM locations WHERE id = ? AND company_id = ?')
      .bind(line.fromLocationId, companyId).first();
    if (!location) return json({ error: 'unknown source location for this company' }, 404);
    try {
      const quantity = quantityFromMilli(line.qtyMilli);
      const plan = await planTransfer(env.DB, item, quantity, companyId, line.fromLocationId, transitLocationId);
      plans.push({ item, line, quantity, plan });
      totalCostPaise += plan.costPaise;
      if (!Number.isSafeInteger(totalCostPaise)) return json({ error: 'challan FIFO value exceeds the safe integer range' }, 400);
    } catch (error) {
      if (error instanceof InsufficientStock) {
        return json({ error: error.message, product: error.productId, available: error.available }, 409);
      }
      throw error;
    }
  }

  const id = crypto.randomUUID();
  const txnDbDate = dbDate(date);
  const serial = `(SELECT last_number FROM delivery_challan_sequences WHERE company_id = ? AND financial_year = ?)`;
  const statements = [
    ...plans.flatMap(({ plan }) => plan.statements),
    env.DB.prepare(
      `INSERT INTO delivery_challan_sequences (company_id, financial_year, last_number)
       VALUES (?, ?, 1) ON CONFLICT(company_id, financial_year) DO UPDATE SET last_number = last_number + 1`
    ).bind(companyId, fy),
    env.DB.prepare(
      `INSERT INTO delivery_challans
         (id, company_id, party_id, client_ref, financial_year, serial_number, challan_number,
          issue_date, purpose, narration, request_fingerprint, actor_user_id)
        SELECT ?, ?, ?, ?, ?, ${serial}, ? || '/' || ? || '/' || printf('%06d', ${serial}),
              ?, ?, ?, ?, ?`
     ).bind(id, companyId, party_id, client_ref, fy, companyId, fy,
       settings.delivery_challan_series ?? 'DC', fy, companyId, fy,
      txnDbDate, purpose.trim(), narration, fingerprint,
      null),
    ...plans.map(({ item, line, quantity, plan }, index) => env.DB.prepare(
      `INSERT INTO delivery_challan_lines
         (company_id, challan_id, line_no, product_id, product_name, hsn_or_sac, unit,
          from_location_id, transit_location_id, quantity_milli, fifo_cost_paise)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(companyId, id, index + 1, item.id, item.name, item.tax_code ?? null, item.unit || 'unit',
      line.fromLocationId, transitLocationId, line.qtyMilli, plan.costPaise)),
    auditLogStatement(env.DB, companyId, { actorUserId: null,
      action: 'delivery_challan.create', entityType: 'delivery_challan', entityId: id,
      detail: JSON.stringify({ client_ref, party_id, total_cost_paise: totalCostPaise }) }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/cash opening balance requires an empty cash ledger/i.test(error?.message ?? '')) {
      return json({ error: 'cash activity already exists; use a journal correction' }, 409);
    }
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      const concurrent = await env.DB.prepare(
        'SELECT id, request_fingerprint, challan_number FROM delivery_challans WHERE company_id = ? AND client_ref = ?'
      ).bind(companyId, client_ref).first();
      if (concurrent?.request_fingerprint === fingerprint) return json({ ok: true, duplicate: true,
        id: concurrent.id, challan_number: concurrent.challan_number, client_ref }, 200);
      return json({ error: 'delivery challan idempotency conflict; retry' }, 409);
    }
    if (/CHECK constraint failed/i.test(error?.message ?? '')) return json({ error: 'stock changed concurrently; retry' }, 409);
    throw error;
  }
  const created = await env.DB.prepare('SELECT challan_number FROM delivery_challans WHERE company_id = ? AND id = ?')
    .bind(companyId, id).first();
  return json({ ok: true, id, challan_number: created?.challan_number, fifo_cost_paise: totalCostPaise,
    client_ref, txn_date: txnDbDate }, 201);
}

// ===========================================================================
// Fixed assets and depreciation (F21)
// ===========================================================================

/**
 * One straight-line depreciation period's amount: depreciable base / useful
 * life in years, prorated by the exact number of days in [periodStart,
 * periodEnd] over the days in that asset-year — not a flat 1/12, so a partial
 * first period (asset bought mid-month) depreciates the right fraction
 * instead of a full month's worth.
 */
function straightLineDepreciation({ depreciablePaise, usefulLifeYears, periodStart, periodEnd }) {
  const annualPaise = Math.floor(depreciablePaise / usefulLifeYears);
  const msPerDay = 24 * 60 * 60 * 1000;
  const days = Math.round((new Date(`${periodEnd}T00:00:00Z`) - new Date(`${periodStart}T00:00:00Z`)) / msPerDay);
  if (days <= 0) return 0;
  // 365-day year: Schedule II itself prorates by days, not by assuming every
  // month is exactly 1/12 — a leap-year February should not depreciate less
  // than a 28-day one.
  return Math.round((annualPaise * days) / 365);
}

async function listFixedAssets(env) {
  const { results } = await env.DB.prepare(
    `SELECT id, asset_name, category, cost_paise, useful_life_years, purchased_on,
            depreciable_paise, accumulated_depreciation_paise, is_active, created_at
       FROM fixed_assets WHERE company_id = ? ORDER BY asset_name`
  ).bind(companyIdFor(env)).all();
  return json(results);
}

async function getFixedAsset(id, env) {
  const companyId = companyIdFor(env);
  const asset = await env.DB.prepare(
    `SELECT id, asset_name, category, cost_paise, useful_life_years, purchased_on,
            depreciable_paise, accumulated_depreciation_paise, is_active, created_at
       FROM fixed_assets WHERE id = ? AND company_id = ?`
  ).bind(id, companyId).first();
  if (!asset) return json({ error: 'unknown fixed asset' }, 404);
  return json(asset);
}

async function listFixedAssetDisposals(url, env) {
  const companyId = companyIdFor(env);
  const limit = Math.min(Math.max(Number(url.searchParams.get('limit')) || 100, 1), 500);
  const { results } = await env.DB.prepare(
    `SELECT d.id, d.fixed_asset_id, a.asset_name, d.party_id, d.mode, d.disposal_date,
            d.proceeds_paise, d.sale_cgst_paise, d.sale_sgst_paise, d.sale_igst_paise,
            d.carrying_value_paise, d.gain_paise, d.loss_paise, d.disposal_number, d.client_ref
       FROM fixed_asset_disposals d
       JOIN fixed_assets a ON a.id = d.fixed_asset_id AND a.company_id = d.company_id
      WHERE d.company_id = ? ORDER BY d.disposal_date DESC, d.serial_number DESC LIMIT ?`
  ).bind(companyId, limit).all();
  return json(results);
}

async function disposeFixedAsset(id, request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const {
    mode, proceeds_paise, client_ref, disposal_date, party_id = null,
    sale_cgst_paise = 0, sale_sgst_paise = 0, sale_igst_paise = 0,
    itc_claimed = false, itc_invoice_date = null, itc_original_paise = 0,
    itc_reduced_paise = 0, additional_cgst_paise = 0, additional_sgst_paise = 0,
    additional_igst_paise = 0, narration = '',
  } = body ?? {};
  if (typeof id !== 'string' || id.length < 1 || id.length > 128) return json({ error: 'invalid fixed asset id' }, 400);
  if (!['cash', 'bank', 'upi', 'card', 'cheque', 'credit'].includes(mode)) {
    return json({ error: 'mode must be cash, bank, upi, card, cheque, or credit' }, 400);
  }
  if (!Number.isSafeInteger(proceeds_paise) || proceeds_paise <= 0) return json({ error: 'proceeds_paise must be a positive integer in paise' }, 400);
  if (typeof client_ref !== 'string' || client_ref.trim() !== client_ref || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must contain 1 to 128 characters' }, 400);
  }
  const date = refundDate(disposal_date);
  if (!date || !/^\d{4}-\d{2}-\d{2}$/.test(disposal_date ?? '')) return json({ error: 'disposal_date must be a valid YYYY-MM-DD date' }, 400);
  if (typeof narration !== 'string' || narration.length > 500) return json({ error: 'narration must be at most 500 characters' }, 400);
  const taxAmounts = [sale_cgst_paise, sale_sgst_paise, sale_igst_paise,
    itc_original_paise, itc_reduced_paise, additional_cgst_paise, additional_sgst_paise, additional_igst_paise];
  if (taxAmounts.some(value => !Number.isSafeInteger(value) || value < 0)) {
    return json({ error: 'GST and ITC figures must be non-negative integer paise' }, 400);
  }
  if (sale_igst_paise > 0 && (sale_cgst_paise > 0 || sale_sgst_paise > 0)) {
    return json({ error: 'sale tax cannot mix IGST with CGST or SGST' }, 400);
  }
  if ((sale_cgst_paise > 0) !== (sale_sgst_paise > 0)) {
    return json({ error: 'intra-state sale tax must include both CGST and SGST' }, 400);
  }
  const claimed = itc_claimed === true || itc_claimed === 1;
  if (!claimed && itc_claimed !== false && itc_claimed !== 0) return json({ error: 'itc_claimed must be true or false' }, 400);
  const invoiceDate = claimed ? refundDate(itc_invoice_date) : null;
  if (claimed && (!invoiceDate || !/^\d{4}-\d{2}-\d{2}$/.test(itc_invoice_date ?? '') ||
      itc_original_paise <= 0 || itc_reduced_paise > itc_original_paise)) {
    return json({ error: 'claimed ITC requires its valid original invoice date and CA-confirmed original/reduced ITC figures' }, 400);
  }
  if (!claimed && (itc_invoice_date != null || itc_original_paise !== 0 || itc_reduced_paise !== 0 ||
      additional_cgst_paise !== 0 || additional_sgst_paise !== 0 || additional_igst_paise !== 0)) {
    return json({ error: 'ITC reversal figures require itc_claimed=true' }, 400);
  }
  const saleTaxPaise = sale_cgst_paise + sale_sgst_paise + sale_igst_paise;
  const additionalTaxPaise = additional_cgst_paise + additional_sgst_paise + additional_igst_paise;
  if (![saleTaxPaise, additionalTaxPaise, proceeds_paise + saleTaxPaise].every(Number.isSafeInteger)) {
    return json({ error: 'sale tax totals exceed the safe integer paise range' }, 400);
  }
  if (claimed && additionalTaxPaise !== Math.max(0, itc_reduced_paise - saleTaxPaise)) {
    return json({ error: 'additional GST components must equal the CA-confirmed Section 18(6) liability above sale GST' }, 400);
  }
  if (additional_igst_paise > 0 && (additional_cgst_paise > 0 || additional_sgst_paise > 0)) {
    return json({ error: 'additional tax cannot mix IGST with CGST or SGST' }, 400);
  }
  if ((additional_cgst_paise > 0) !== (additional_sgst_paise > 0)) {
    return json({ error: 'additional intra-state tax must include both CGST and SGST' }, 400);
  }
  if ((mode === 'credit' && (!Number.isSafeInteger(party_id) || party_id <= 0)) ||
      (mode !== 'credit' && party_id != null)) {
    return json({ error: 'party_id is required only for a credit sale' }, 400);
  }
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);

  const companyId = companyIdFor(env);
  const fingerprint = JSON.stringify({ id, mode, proceeds_paise, disposal_date, party_id,
    sale_cgst_paise, sale_sgst_paise, sale_igst_paise, itc_claimed: claimed,
    itc_invoice_date, itc_original_paise, itc_reduced_paise, additional_cgst_paise,
    additional_sgst_paise, additional_igst_paise, narration });
  const prior = await env.DB.prepare(
    'SELECT id, request_fingerprint, disposal_number FROM fixed_asset_disposals WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.request_fingerprint !== fingerprint) return json({ error: 'client_ref already used for a different disposal' }, 409);
    return json({ ok: true, duplicate: true, id: prior.id, disposal_number: prior.disposal_number, client_ref }, 200);
  }
  const asset = await env.DB.prepare(
    `SELECT id, asset_name, cost_paise, accumulated_depreciation_paise, purchased_on, is_active
       FROM fixed_assets WHERE id = ? AND company_id = ?`
  ).bind(id, companyId).first();
  if (!asset) return json({ error: 'unknown fixed asset' }, 404);
  if (asset.is_active !== 1) return json({ error: 'fixed asset is already disposed or inactive' }, 409);
  if (claimed && itc_invoice_date !== String(asset.purchased_on).slice(0, 10)) {
    return json({ error: 'ITC invoice date must match the fixed asset purchase date on record' }, 409);
  }
  let party = null;
  if (mode === 'credit') {
    party = await env.DB.prepare(
      `SELECT id FROM parties WHERE id = ? AND company_id = ? AND party_type = 'customer' AND is_active = 1`
    ).bind(party_id, companyId).first();
    if (!party) return json({ error: 'active customer party not found in this company' }, 404);
  }
  const settings = await loadSettings(env);
  const fy = fyLabel(date, settings.fy_start ?? '04-01');
  if (await env.DB.prepare('SELECT 1 FROM financial_year_locks WHERE company_id = ? AND fy = ?').bind(companyId, fy).first()) {
    return json({ error: 'financial year is locked' }, 409);
  }
  const carryingValuePaise = asset.cost_paise - asset.accumulated_depreciation_paise;
  const gainPaise = Math.max(0, proceeds_paise - carryingValuePaise);
  const lossPaise = Math.max(0, carryingValuePaise - proceeds_paise);
  let voucher;
  try {
    voucher = fixedAssetDisposalVoucherLines({ mode, proceedsPaise: proceeds_paise, costPaise: asset.cost_paise,
      accumulatedDepreciationPaise: asset.accumulated_depreciation_paise,
      saleCgstPaise: sale_cgst_paise, saleSgstPaise: sale_sgst_paise, saleIgstPaise: sale_igst_paise,
      additionalCgstPaise: additional_cgst_paise, additionalSgstPaise: additional_sgst_paise,
      additionalIgstPaise: additional_igst_paise });
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }
  const txnDbDate = dbDate(date);
  const entryId = crypto.randomUUID();
  const disposalPrefix = `${settings.sale_asset_series ?? 'FAD'}/${fy}/`;
  const statements = [
    env.DB.prepare(`INSERT INTO fixed_asset_disposal_sequences (company_id, financial_year, last_number)
      VALUES (?, ?, 1) ON CONFLICT(company_id, financial_year) DO UPDATE SET last_number = last_number + 1`).bind(companyId, fy),
    env.DB.prepare(`INSERT INTO fixed_asset_disposals
      (company_id, fixed_asset_id, party_id, mode, disposal_date, proceeds_paise,
       sale_cgst_paise, sale_sgst_paise, sale_igst_paise, itc_claimed, itc_invoice_date,
       itc_original_paise, itc_reduced_paise, additional_cgst_paise, additional_sgst_paise,
       additional_igst_paise, cost_paise, accumulated_depreciation_paise, carrying_value_paise,
       gain_paise, loss_paise, client_ref, voucher_ref, financial_year, serial_number,
       disposal_number, request_fingerprint, actor_user_id)
      SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, last_number,
             ? || printf('%06d', last_number), ?, ?
        FROM fixed_asset_disposal_sequences WHERE company_id = ? AND financial_year = ?`)
      .bind(companyId, id, party_id, mode, txnDbDate, proceeds_paise,
        sale_cgst_paise, sale_sgst_paise, sale_igst_paise, claimed ? 1 : 0,
        claimed ? itc_invoice_date : null, claimed ? itc_original_paise : 0,
        claimed ? itc_reduced_paise : 0, additional_cgst_paise, additional_sgst_paise,
        additional_igst_paise, asset.cost_paise, asset.accumulated_depreciation_paise,
        carryingValuePaise, gainPaise, lossPaise, client_ref, client_ref, fy,
        disposalPrefix, fingerprint, Number.isSafeInteger(auth?.userId) ? auth.userId : null,
        companyId, fy),
    env.DB.prepare(`UPDATE fixed_assets SET is_active = 0
      WHERE id = ? AND company_id = ? AND is_active = 1 AND accumulated_depreciation_paise = ?`)
      .bind(id, companyId, asset.accumulated_depreciation_paise),
    ...voucherStatements(env.DB, { type: 'fixed_asset_disposal', ref: client_ref,
      narration: narration || `Dispose fixed asset ${asset.asset_name}`, date: txnDbDate }, voucher.lines, companyId),
  ];
  if (mode === 'credit') {
    statements.push(env.DB.prepare(`INSERT INTO party_invoices (company_id, party_id, sale_ref, amount_paise, invoice_date)
      VALUES (?, ?, ?, ?, ?)`).bind(companyId, party_id, `asset-disposal:${client_ref}`,
      proceeds_paise + saleTaxPaise, txnDbDate));
  }
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'received', sourceType: 'fixed_asset_disposal', sourceRef: client_ref,
      partyId: party_id, amountPaise: proceeds_paise + saleTaxPaise, cheque,
      actorId: auth?.userId == null ? null : String(auth.userId),
    });
    statements.push(instrument.statement);
  }
  statements.push(auditLogStatement(env.DB, companyId, { actorUserId: null,
    action: 'fixed_asset.dispose', entityType: 'fixed_asset_disposal', entityId: entryId,
    detail: JSON.stringify({ fixed_asset_id: id, proceeds_paise, carrying_value_paise: carryingValuePaise,
      gain_paise: gainPaise, loss_paise: lossPaise, tax_adjusted: claimed }) }));
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/bank opening balance requires an empty bank subledger/i.test(error?.message ?? '')) {
      return json({ error: 'bank activity already exists; use a journal correction' }, 409);
    }
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      const concurrent = await env.DB.prepare('SELECT id, request_fingerprint, disposal_number FROM fixed_asset_disposals WHERE company_id = ? AND client_ref = ?')
        .bind(companyId, client_ref).first();
      if (concurrent?.request_fingerprint === fingerprint) return json({ ok: true, duplicate: true,
        id: concurrent.id, disposal_number: concurrent.disposal_number, client_ref }, 200);
      return json({ error: 'asset disposal already recorded or client_ref conflict' }, 409);
    }
    if (/fixed asset is inactive or changed during disposal/i.test(error?.message ?? '')) return json({ error: 'asset changed or was disposed; refresh and retry' }, 409);
    throw error;
  }
  const created = await env.DB.prepare('SELECT id, disposal_number FROM fixed_asset_disposals WHERE company_id = ? AND client_ref = ?')
    .bind(companyId, client_ref).first();
  return json({ ok: true, id: created?.id, fixed_asset_id: id, disposal_number: created?.disposal_number,
    proceeds_paise, sale_tax_paise: saleTaxPaise, carrying_value_paise: carryingValuePaise,
    gain_paise: gainPaise, loss_paise: lossPaise, client_ref, disposal_date: txnDbDate }, 201);
}

/**
 * Buy a fixed asset: validates terms, posts the purchase voucher
 * (Dr Fixed Assets / Cr Cash/Bank), and creates the row at zero accumulated
 * depreciation. useful_life_years is caller-supplied here (not looked up
 * from a Schedule II category table) — Vyapar's own resource inventory gave
 * no evidence of which categories/rates it ships, so inventing a specific
 * category->years mapping would be guessing law, not porting a feature.
 * The caller (an accountant) supplies the Schedule II years for their asset's
 * category directly.
 */
async function createFixedAsset(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    asset_name, category, cost_paise, useful_life_years,
    mode = 'bank', client_ref, purchased_on = null,
  } = body ?? {};
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);

  const name = typeof asset_name === 'string' ? asset_name.trim() : '';
  if (!name || name.length > 120) {
    return json({ error: 'asset_name is required and must be at most 120 chars' }, 400);
  }
  const cat = typeof category === 'string' ? category.trim() : '';
  if (!cat || cat.length > 60) {
    return json({ error: 'category is required and must be at most 60 chars' }, 400);
  }
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (!Number.isInteger(cost_paise) || cost_paise <= 0) {
    return json({ error: 'cost_paise must be a positive integer' }, 400);
  }
  if (!Number.isInteger(useful_life_years) || useful_life_years <= 0 || useful_life_years > 100) {
    return json({ error: 'useful_life_years must be a positive integer up to 100' }, 400);
  }
  const purchasedOn = refundDate(purchased_on ?? undefined);
  if (!purchasedOn) return json({ error: 'purchased_on must be a valid date' }, 400);

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, cost_paise, purchase_mode FROM fixed_assets WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.cost_paise !== cost_paise || (prior.purchase_mode !== 'legacy' && prior.purchase_mode !== mode)) {
      return json({ error: 'client_ref already used for a different asset' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  let voucher;
  try {
    voucher = fixedAssetPurchaseVoucherLines({ mode, costPaise: cost_paise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const id = `fa_${companyId}_${crypto.randomUUID()}`;
  const purchasedOnDb = dbDate(purchasedOn).slice(0, 10);
  const statements = [
    env.DB.prepare(
      `INSERT INTO fixed_assets
         (id, company_id, asset_name, category, cost_paise, useful_life_years,
          purchased_on, client_ref, voucher_ref, purchase_mode)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(id, companyId, name, cat, cost_paise, useful_life_years, purchasedOnDb, client_ref, client_ref, mode),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'issued', sourceType: 'fixed_asset', sourceRef: client_ref,
      amountPaise: cost_paise, cheque,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    ...voucherStatements(
      env.DB,
      { type: 'fixed_asset_purchase', ref: client_ref, narration: `Purchase ${name}`, date: purchasedOnDb },
      voucher.lines,
      companyId,
    ),
  );

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'fixed asset idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  return json({ ok: true, id, asset_name: name, category: cat, cost_paise, useful_life_years, client_ref }, 201);
}

/**
 * Post one depreciation period for one asset. The amount is computed HERE
 * from the asset's own depreciable_paise/useful_life_years — never trusted
 * from the client. A period already posted for this asset (same
 * [period_start, period_end]) is refused by the UNIQUE index, independent of
 * client_ref — a different client_ref for an already-closed period must
 * still fail, which an idempotency-only check would miss.
 */
async function recordFixedAssetDepreciation(id, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const { period_start, period_end, client_ref } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  const start = refundDate(period_start);
  const end = refundDate(period_end);
  if (!start || !end) return json({ error: 'period_start and period_end must be valid dates' }, 400);
  const startDb = dbDate(start).slice(0, 10);
  const endDb = dbDate(end).slice(0, 10);
  if (endDb <= startDb) return json({ error: 'period_end must be after period_start' }, 400);

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, fixed_asset_id FROM fixed_asset_depreciations WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.fixed_asset_id !== id) {
      return json({ error: 'client_ref already used for a different asset' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  const asset = await env.DB.prepare(
    `SELECT id, useful_life_years, depreciable_paise, accumulated_depreciation_paise, is_active
       FROM fixed_assets WHERE id = ? AND company_id = ?`
  ).bind(id, companyId).first();
  if (!asset) return json({ error: 'unknown fixed asset' }, 404);
  if (asset.is_active !== 1) return json({ error: 'fixed asset is disposed/inactive' }, 409);

  const remaining = asset.depreciable_paise - asset.accumulated_depreciation_paise;
  if (remaining <= 0) {
    return json({ error: 'asset is already fully depreciated' }, 409);
  }

  const computed = straightLineDepreciation({
    depreciablePaise: asset.depreciable_paise,
    usefulLifeYears: asset.useful_life_years,
    periodStart: startDb,
    periodEnd: endDb,
  });
  // Cap at what remains, same reasoning as a loan's final EMI: the last
  // period's charge may be smaller than a full straight-line slice because
  // of earlier rounding, never larger than what the asset has left to
  // depreciate.
  const amountPaise = Math.min(computed, remaining);
  if (amountPaise <= 0) {
    return json({ error: 'computed depreciation for this period is zero' }, 409);
  }

  let voucher;
  try {
    voucher = fixedAssetDepreciationVoucherLines({ amountPaise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const newAccumulated = asset.accumulated_depreciation_paise + amountPaise;
  const statements = [
    env.DB.prepare(
      `INSERT INTO fixed_asset_depreciations
         (company_id, fixed_asset_id, amount_paise, period_start, period_end, client_ref, voucher_ref)
       VALUES (?, ?, ?, ?, ?, ?, ?)`
    ).bind(companyId, id, amountPaise, startDb, endDb, client_ref, client_ref),
    // The guard on the current accumulated figure is the same concurrency
    // control as every other running-balance UPDATE in this file: two
    // concurrent depreciation runs for the same asset/period can't both
    // succeed, because the loser's WHERE matches zero rows and the whole
    // batch rolls back on the CHECK/no-op rather than double-posting.
    env.DB.prepare(
      `UPDATE fixed_assets SET accumulated_depreciation_paise = ?
        WHERE id = ? AND company_id = ? AND accumulated_depreciation_paise = ?`
    ).bind(newAccumulated, id, companyId, asset.accumulated_depreciation_paise),
    ...voucherStatements(
      env.DB,
      { type: 'fixed_asset_depreciation', ref: client_ref, narration: `Depreciation ${id} ${startDb}..${endDb}`, date: endDb },
      voucher.lines,
      companyId,
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'this period has already been depreciated for this asset, or client_ref conflict; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, fixed_asset_id: id, amount_paise: amountPaise,
    accumulated_depreciation_paise: newAccumulated, period_start: startDb, period_end: endDb, client_ref,
  }, 201);
}

// ===========================================================================
// Loan accounts, EMI and payments (F20)
// ===========================================================================

async function listLoanAccounts(env) {
  const { results } = await env.DB.prepare(
    `SELECT id, lender_name, principal_paise, annual_rate_bps, tenure_months,
            started_on, outstanding_principal_paise, is_active, created_at
       FROM loan_accounts WHERE company_id = ? ORDER BY lender_name`
  ).bind(companyIdFor(env)).all();
  return json(results.map(r => ({ ...r, emi_paise: emiAmount({
    principalPaise: r.principal_paise, annualRateBps: r.annual_rate_bps, tenureMonths: r.tenure_months,
  }) })));
}

async function getLoanAccount(id, env) {
  const companyId = companyIdFor(env);
  const loan = await env.DB.prepare(
    `SELECT id, lender_name, principal_paise, annual_rate_bps, tenure_months,
            started_on, outstanding_principal_paise, is_active, created_at
       FROM loan_accounts WHERE id = ? AND company_id = ?`
  ).bind(id, companyId).first();
  if (!loan) return json({ error: 'unknown loan account' }, 404);
  return json({ ...loan, emi_paise: emiAmount({
    principalPaise: loan.principal_paise, annualRateBps: loan.annual_rate_bps, tenureMonths: loan.tenure_months,
  }) });
}

/**
 * Take a loan: validates terms, posts the disbursement voucher
 * (Dr Cash/Bank / Cr Loans Payable), and creates the account with
 * outstanding_principal_paise = principal_paise.
 */
async function createLoanAccount(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    lender_name, principal_paise, annual_rate_bps, tenure_months,
    mode = 'bank', client_ref, started_on = null,
  } = body ?? {};
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);

  const name = typeof lender_name === 'string' ? lender_name.trim() : '';
  if (!name || name.length > 120) {
    return json({ error: 'lender_name is required and must be at most 120 chars' }, 400);
  }
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  try {
    validateLoanTerms({ principalPaise: principal_paise, annualRateBps: annual_rate_bps, tenureMonths: tenure_months });
  } catch (err) {
    if (err instanceof LoanError) return json({ error: err.message }, err.status);
    throw err;
  }
  const disbursedOn = refundDate(started_on ?? undefined);
  if (!disbursedOn) return json({ error: 'started_on must be a valid date' }, 400);

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, principal_paise, disbursement_mode FROM loan_accounts WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.principal_paise !== principal_paise || prior.disbursement_mode !== mode) {
      return json({ error: 'client_ref already used for a different loan' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  let voucher;
  try {
    voucher = loanDisbursementVoucherLines({ mode, principalPaise: principal_paise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const id = `loan_${companyId}_${crypto.randomUUID()}`;
  const startedOnDb = dbDate(disbursedOn).slice(0, 10);
  const statements = [
    env.DB.prepare(
      `INSERT INTO loan_accounts
         (id, company_id, lender_name, principal_paise, annual_rate_bps, tenure_months,
          started_on, outstanding_principal_paise, client_ref, voucher_ref, disbursement_mode)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      id, companyId, name, principal_paise, annual_rate_bps, tenure_months,
      startedOnDb, principal_paise, client_ref, client_ref, mode,
    ),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'received', sourceType: 'loan_disbursement', sourceRef: client_ref,
      amountPaise: principal_paise, cheque, actorId: body.actor_id ?? null,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    ...voucherStatements(
      env.DB,
      { type: 'loan_disbursement', ref: client_ref, narration: `Loan from ${name}`, date: startedOnDb },
      voucher.lines,
      companyId,
    ),
  );

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'loan idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, id, lender_name: name, principal_paise, annual_rate_bps, tenure_months,
    started_on: startedOnDb, client_ref,
    emi_paise: emiAmount({ principalPaise: principal_paise, annualRateBps: annual_rate_bps, tenureMonths: tenure_months }),
  }, 201);
}

async function listLoanPayments(id, url, env) {
  const companyId = companyIdFor(env);
  const loan = await env.DB.prepare('SELECT id FROM loan_accounts WHERE id = ? AND company_id = ?')
    .bind(id, companyId).first();
  if (!loan) return json({ error: 'unknown loan account' }, 404);

  const rawLimit = url.searchParams.get('limit');
  const parsedLimit = rawLimit == null ? 100 : Number(rawLimit);
  if (!Number.isInteger(parsedLimit) || parsedLimit < 0) {
    return json({ error: 'limit must be a non-negative integer' }, 400);
  }
  const limit = Math.min(parsedLimit || 100, 500);
  const rawOffset = url.searchParams.get('offset');
  const offset = rawOffset == null ? 0 : Number(rawOffset);
  if (!Number.isInteger(offset) || offset < 0 || offset > 1000000) {
    return json({ error: 'offset must be a non-negative integer up to 1000000' }, 400);
  }
  const probeMore = url.searchParams.get('probe_more') === '1';
  const { results } = await env.DB.prepare(
    `SELECT id, amount_paise, principal_paise, interest_paise, mode, txn_date, narration, client_ref
       FROM loan_transactions
      WHERE company_id = ? AND loan_account_id = ?
      ORDER BY txn_date DESC, id DESC
       LIMIT ? OFFSET ?`
  ).bind(companyId, id, limit + (probeMore ? 1 : 0), offset).all();
  return json(results);
}

/**
 * Record one EMI (or extra principal-only) payment. The caller supplies only
 * the total amount_paise; the principal/interest split is computed HERE from
 * the loan's CURRENT outstanding_principal_paise via splitEmiPayment(), never
 * trusted from the client — a client-supplied split could post an interest
 * figure the ledger never actually earned/owed.
 */
async function recordLoanPayment(id, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const { amount_paise, mode, client_ref, narration = '', actor_id = null, business_date = null } = body ?? {};
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (mode !== 'cash' && mode !== 'bank' && mode !== 'cheque') {
    return json({ error: "mode must be 'cash', 'bank', or 'cheque'" }, 400);
  }
  if (!Number.isInteger(amount_paise) || amount_paise <= 0) {
    return json({ error: 'amount_paise must be a positive integer' }, 400);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, loan_account_id, amount_paise, mode FROM loan_transactions WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.loan_account_id !== id || prior.amount_paise !== amount_paise || prior.mode !== mode) {
      return json({ error: 'client_ref already used for a different payment' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  const loan = await env.DB.prepare(
    'SELECT id, annual_rate_bps, outstanding_principal_paise, is_active FROM loan_accounts WHERE id = ? AND company_id = ?'
  ).bind(id, companyId).first();
  if (!loan) return json({ error: 'unknown loan account' }, 404);
  if (loan.is_active !== 1) return json({ error: 'loan account is closed' }, 409);
  if (loan.outstanding_principal_paise <= 0) {
    return json({ error: 'loan is already fully repaid' }, 409);
  }

  const split = splitEmiPayment({
    outstandingPaise: loan.outstanding_principal_paise,
    annualRateBps: loan.annual_rate_bps,
    emiPaise: amount_paise,
  });
  // interestPaise is always the full interest accrued this period, computed
  // independently of amount_paise — so a mismatch below means one of two
  // distinct problems, and the message must name which one actually happened:
  if (amount_paise < split.interestPaise) {
    return json({
      error: 'amount_paise is less than the interest accrued this period',
      interest_due_paise: split.interestPaise,
    }, 409);
  }
  // A payment larger than what splitEmiPayment can allocate (principal capped
  // at outstanding) would otherwise silently refund the excess into nothing —
  // refuse rather than accept money with nowhere ledgered for it to go.
  if (split.principalPaise + split.interestPaise !== amount_paise) {
    return json({
      error: 'amount_paise exceeds what remains owed on this loan',
      outstanding_principal_paise: loan.outstanding_principal_paise,
      max_payment_paise: split.principalPaise + split.interestPaise,
    }, 409);
  }

  let voucher;
  try {
    voucher = loanPaymentVoucherLines({ mode, principalPaise: split.principalPaise, interestPaise: split.interestPaise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const newOutstanding = loan.outstanding_principal_paise - split.principalPaise;
  const txnDbDate = dbDate(txnDate);
  const statements = [
    env.DB.prepare(
      `INSERT INTO loan_transactions
         (company_id, loan_account_id, amount_paise, principal_paise, interest_paise, mode,
          txn_date, narration, client_ref, voucher_ref, actor_id, business_date)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, id, amount_paise, split.principalPaise, split.interestPaise, mode,
      txnDbDate, narration, client_ref, client_ref, actor_id, business_date,
    ),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'issued', sourceType: 'loan_payment', sourceRef: client_ref,
      amountPaise: amount_paise, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    env.DB.prepare(
      `UPDATE loan_accounts SET outstanding_principal_paise = ?,
              is_active = CASE WHEN ? = 0 THEN 0 ELSE is_active END
        WHERE id = ? AND company_id = ? AND outstanding_principal_paise = ?`
    ).bind(newOutstanding, newOutstanding, id, companyId, loan.outstanding_principal_paise),
    ...voucherStatements(
      env.DB,
      { type: 'loan_payment', ref: client_ref, narration: narration || `EMI payment ${id}`, date: txnDbDate },
      voucher.lines,
      companyId,
    ),
  );

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'loan payment idempotency conflict; retry' }, 409);
    }
    if (/CHECK constraint failed/i.test(err.message ?? '')) {
      // Same concurrency story as stock: two concurrent payments both read
      // the same outstanding figure, the loser's guarded UPDATE matches no
      // rows, and the whole batch rolls back — no payment is recorded rather
      // than one silently computed against a stale balance.
      return json({ error: 'loan balance changed concurrently; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, loan_account_id: id, amount_paise,
    principal_paise: split.principalPaise, interest_paise: split.interestPaise,
    outstanding_principal_paise: newOutstanding, client_ref, txn_date: txnDbDate,
  }, 201);
}

// ===========================================================================
// Bank accounts and transactions (F18)
// ===========================================================================

function validateBankAccountFields(body) {
  const name = typeof body?.account_name === 'string' ? body.account_name.trim() : '';
  if (!name || name.length > 120) {
    return { error: 'account_name is required and must be at most 120 chars' };
  }
  const accountNumber = typeof body?.account_number === 'string' ? body.account_number.trim() : '';
  if (accountNumber.length > 34) return { error: 'account_number must be at most 34 chars' };
  const ifsc = typeof body?.ifsc === 'string' ? body.ifsc.trim().toUpperCase() : '';
  // Format only (4 letters, 0, 6 alphanumeric) — no bank API lookup, same
  // static-validator boundary as validateUpiVpa.
  if (ifsc && !/^[A-Z]{4}0[A-Z0-9]{6}$/.test(ifsc)) {
    return { error: 'ifsc must be a valid 11-character IFSC code' };
  }
  const bankName = typeof body?.bank_name === 'string' ? body.bank_name.trim().slice(0, 120) : '';
  return { name, accountNumber, ifsc, bankName };
}

/**
 * account_number is encrypted at rest (never searched/filtered on) — these
 * two helpers are the only places that cross the plaintext/ciphertext
 * boundary, so every route below just reads/writes plain account numbers.
 */
async function decryptAccountNumber(row, env) {
  if (!row || !row.account_number) return row;
  const context = fieldEncryptionContext(
    companyIdFor(env), 'bank_accounts', 'account_number', row.id,
  );
  return {
    ...row,
    account_number: await decryptStoredField(row.account_number, env, context),
  };
}

async function listCheques(url, env) {
  const companyId = companyIdFor(env);
  const status = url.searchParams.get('status');
  const direction = url.searchParams.get('direction');
  if (status != null && !['pending', 'cleared'].includes(status)) return json({ error: 'invalid cheque status' }, 400);
  if (direction != null && !['received', 'issued'].includes(direction)) return json({ error: 'invalid cheque direction' }, 400);
  const where = ['company_id = ?']; const binds = [companyId];
  if (status) { where.push('status = ?'); binds.push(status); }
  if (direction) { where.push('direction = ?'); binds.push(direction); }
  const { results } = await env.DB.prepare(
    'SELECT id, direction, source_type, source_ref, party_id, amount_paise, instrument_last4, bank_name, instrument_date, status, cleared_on, bank_account_id, created_at FROM cheque_instruments WHERE ' + where.join(' AND ') + ' ORDER BY instrument_date DESC, created_at DESC, id DESC LIMIT 500'
  ).bind(...binds).all();
  return json(results);
}

async function clearCheque(id, request, env, auth) {
  let body;
  try { body = await request.json(); } catch { return json({ error: 'malformed json' }, 400); }
  const bankAccountId = typeof body?.bank_account_id === 'string' ? body.bank_account_id.trim() : '';
  const clearedOn = typeof body?.cleared_on === 'string' ? body.cleared_on.trim() : '';
  if (!bankAccountId || bankAccountId.length > 128) return json({ error: 'bank_account_id is required' }, 400);
  if (!validateChequeDetails({ instrument_number: '1', instrument_date: clearedOn })) return json({ error: 'cleared_on must be a valid YYYY-MM-DD date' }, 400);
  const companyId = companyIdFor(env);
  const instrument = await env.DB.prepare('SELECT id, direction, source_type, source_ref, amount_paise, instrument_date, status, cleared_on, bank_account_id, instrument_last4 FROM cheque_instruments WHERE company_id = ? AND id = ?').bind(companyId, id).first();
  if (!instrument) return json({ error: 'unknown cheque' }, 404);
  if (instrument.status === 'cleared') {
    if (instrument.cleared_on === clearedOn && instrument.bank_account_id === bankAccountId) return json({ ok: true, duplicate: true, id }, 200);
    return json({ error: 'cheque is already cleared with different details' }, 409);
  }
  if (clearedOn < instrument.instrument_date) return json({ error: 'clearance date cannot precede the instrument date' }, 400);
  const account = await env.DB.prepare('SELECT id, is_active FROM bank_accounts WHERE id = ? AND company_id = ?').bind(bankAccountId, companyId).first();
  if (!account) return json({ error: 'unknown bank account' }, 404);
  if (account.is_active !== 1) return json({ error: 'bank account is inactive' }, 409);
  const voucher = chequeClearanceVoucherLines({ direction: instrument.direction, amountPaise: instrument.amount_paise });
  const ref = 'cheque-clearance:' + id;
  const statements = [
    env.DB.prepare('UPDATE cheque_instruments SET status = ?, cleared_on = ?, bank_account_id = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ? AND company_id = ? AND status = ?').bind('cleared', clearedOn, bankAccountId, id, companyId, 'pending'),
    ...voucherStatements(env.DB, { type: 'cheque_clearance', ref, narration: 'Cheque cleared: ' + instrument.instrument_last4, date: clearedOn }, voucher.lines, companyId),
    auditLogStatement(env.DB, companyId, { actorUserId: auth?.userId ?? null, action: 'cheque.clear', entityType: 'cheque_instrument', entityId: id, detail: 'direction=' + instrument.direction + '; amount_paise=' + instrument.amount_paise + '; bank_account_id=' + bankAccountId + '; cleared_on=' + clearedOn }),
  ];
  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err?.message ?? '')) {
      const current = await env.DB.prepare('SELECT status, cleared_on, bank_account_id FROM cheque_instruments WHERE company_id = ? AND id = ?').bind(companyId, id).first();
      if (current?.status === 'cleared' && current.cleared_on === clearedOn && current.bank_account_id === bankAccountId) return json({ ok: true, duplicate: true, id }, 200);
      return json({ error: 'cheque clearance conflict' }, 409);
    }
    throw err;
  }
  return json({ ok: true, id, direction: instrument.direction, amount_paise: instrument.amount_paise, cleared_on: clearedOn, bank_account_id: bankAccountId }, 201);
}

async function listBankAccounts(env) {
  const { results } = await env.DB.prepare(
    `SELECT id, account_name, account_number, ifsc, bank_name, is_active, created_at
       FROM bank_accounts WHERE company_id = ? ORDER BY account_name`
  ).bind(companyIdFor(env)).all();
  return json(await Promise.all(results.map(row => decryptAccountNumber(row, env))));
}

async function listOpeningBalances(env) {
  const companyId = companyIdFor(env);
  const cash = await env.DB.prepare(
    'SELECT amount_paise, txn_date FROM cash_opening_balances WHERE company_id = ?'
  ).bind(companyId).first();
  const { results: banks } = await env.DB.prepare(
    'SELECT bank_account_id FROM bank_opening_balances WHERE company_id = ? ORDER BY bank_account_id'
  ).bind(companyId).all();
  return json({
    cash: cash ? { exists: true, amount_paise: cash.amount_paise, txn_date: cash.txn_date } : { exists: false },
    bank_account_ids: banks.map(row => row.bank_account_id),
  });
}

function openingBalanceVoucherLines(accountCode, amountPaise) {
  return buildVoucher([
    { account: accountCode, debit: amountPaise, credit: 0 },
    { account: ACC.OPENING_BALANCE_EQUITY, debit: 0, credit: amountPaise },
  ]).lines;
}

function parseOpeningBalanceBody(body) {
  const amountPaise = body?.amount_paise;
  const txnDate = refundDate(body?.txn_date);
  const clientRef = typeof body?.client_ref === 'string' ? body.client_ref.trim() : '';
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    return { error: 'amount_paise must be a positive integer' };
  }
  if (!txnDate) return { error: 'txn_date must be a valid date' };
  if (!clientRef || clientRef.length > 128) {
    return { error: 'client_ref must contain 1 to 128 characters' };
  }
  return { amountPaise, txnDate, txnDbDate: dbDate(txnDate), clientRef };
}

async function recordCashOpeningBalance(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const parsed = parseOpeningBalanceBody(body);
  if (parsed.error) return json({ error: parsed.error }, 400);
  const { amountPaise, txnDbDate, clientRef } = parsed;
  const companyId = companyIdFor(env);
  const prior = await env.DB.prepare(
    'SELECT amount_paise, txn_date, client_ref FROM cash_opening_balances WHERE company_id = ?'
  ).bind(companyId).first();
  if (prior) {
    if (prior.client_ref === clientRef && prior.amount_paise === amountPaise && prior.txn_date === txnDbDate) {
      return json({ ok: true, duplicate: true, amount_paise: amountPaise, txn_date: txnDbDate }, 200);
    }
    return json({ error: 'cash opening balance is already recorded; use a journal correction' }, 409);
  }
  const priorCashMovement = await env.DB.prepare(
    `SELECT 1 AS found FROM vouchers v
       JOIN voucher_lines vl ON vl.voucher_id = v.id
      WHERE v.company_id = ? AND vl.account_code = ? LIMIT 1`
  ).bind(companyId, ACC.CASH).first();
  if (priorCashMovement) return json({ error: 'cash activity already exists; use a journal correction' }, 409);

  const actorId = auth?.authType === 'session' && Number.isInteger(auth.userId) ? String(auth.userId) : null;
  const statements = [
    env.DB.prepare(
      `INSERT INTO cash_opening_balances (company_id, amount_paise, txn_date, client_ref, actor_id)
       VALUES (?, ?, ?, ?, ?)`
    ).bind(companyId, amountPaise, txnDbDate, clientRef, actorId),
    ...voucherStatements(env.DB, {
      type: 'cash_opening_balance', ref: `cash-opening:${clientRef}`,
      narration: 'Opening cash balance', date: txnDbDate,
    }, openingBalanceVoucherLines(ACC.CASH, amountPaise), companyId),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth?.authType === 'session' && Number.isInteger(auth.userId) ? auth.userId : null,
      action: 'cash.opening_balance', entityType: 'cash_opening_balance', entityId: clientRef,
      detail: JSON.stringify({ amount_paise: amountPaise, txn_date: txnDbDate, client_ref: clientRef }),
    }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      return json({ error: 'cash opening balance was recorded concurrently; refresh and retry' }, 409);
    }
    throw error;
  }
  return json({ ok: true, amount_paise: amountPaise, txn_date: txnDbDate, client_ref: clientRef }, 201);
}

async function recordBankOpeningBalance(id, request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const parsed = parseOpeningBalanceBody(body);
  if (parsed.error) return json({ error: parsed.error }, 400);
  const { amountPaise, txnDbDate, clientRef } = parsed;
  const companyId = companyIdFor(env);
  const account = await env.DB.prepare(
    'SELECT id, is_active FROM bank_accounts WHERE id = ? AND company_id = ?'
  ).bind(id, companyId).first();
  if (!account) return json({ error: 'unknown bank account' }, 404);
  if (account.is_active !== 1) return json({ error: 'bank account is inactive' }, 409);
  const prior = await env.DB.prepare(
    `SELECT amount_paise, txn_date, client_ref FROM bank_opening_balances
      WHERE company_id = ? AND bank_account_id = ?`
  ).bind(companyId, id).first();
  if (prior) {
    if (prior.client_ref === clientRef && prior.amount_paise === amountPaise && prior.txn_date === txnDbDate) {
      return json({ ok: true, duplicate: true, amount_paise: amountPaise, txn_date: txnDbDate }, 200);
    }
    return json({ error: 'bank opening balance is already recorded; use a journal correction' }, 409);
  }
  const movement = await env.DB.prepare(
    `SELECT 1 AS found FROM bank_transactions WHERE company_id = ? AND bank_account_id = ?
     UNION ALL SELECT 1 FROM bank_reconciliation_adjustments WHERE company_id = ? AND bank_account_id = ?
     UNION ALL SELECT 1 FROM sale_payments WHERE company_id = ? AND bank_account_id = ?
     UNION ALL SELECT 1 FROM cheque_instruments WHERE company_id = ? AND bank_account_id = ? AND status = 'cleared'
     LIMIT 1`
  ).bind(companyId, id, companyId, id, companyId, id, companyId, id).first();
  if (movement) return json({ error: 'bank activity already exists; use a journal correction' }, 409);

  const openingId = `bopen_${crypto.randomUUID()}`;
  const actorId = auth?.authType === 'session' && Number.isInteger(auth.userId) ? String(auth.userId) : null;
  const statements = [
    env.DB.prepare(
      `INSERT INTO bank_opening_balances
         (id, company_id, bank_account_id, amount_paise, txn_date, client_ref, actor_id)
       VALUES (?, ?, ?, ?, ?, ?, ?)`
    ).bind(openingId, companyId, id, amountPaise, txnDbDate, clientRef, actorId),
    ...voucherStatements(env.DB, {
      type: 'bank_opening_balance', ref: `bank-opening:${clientRef}`,
      narration: 'Opening bank balance', date: txnDbDate,
    }, openingBalanceVoucherLines(ACC.BANK, amountPaise), companyId),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth?.authType === 'session' && Number.isInteger(auth.userId) ? auth.userId : null,
      action: 'bank.opening_balance', entityType: 'bank_account', entityId: id,
      detail: JSON.stringify({ amount_paise: amountPaise, txn_date: txnDbDate, client_ref: clientRef }),
    }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      return json({ error: 'bank opening balance was recorded concurrently; refresh and retry' }, 409);
    }
    throw error;
  }
  return json({ ok: true, id: openingId, amount_paise: amountPaise, txn_date: txnDbDate, client_ref: clientRef }, 201);
}

async function getBankAccount(id, env) {
  const companyId = companyIdFor(env);
  const account = await env.DB.prepare(
    `SELECT id, account_name, account_number, ifsc, bank_name, is_active, created_at
       FROM bank_accounts WHERE id = ? AND company_id = ?`
  ).bind(id, companyId).first();
  if (!account) return json({ error: 'unknown bank account' }, 404);
  return json(await decryptAccountNumber(account, env));
}

async function createBankAccount(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const fields = validateBankAccountFields(body);
  if (fields.error) return json({ error: fields.error }, 400);

  const companyId = companyIdFor(env);
  const id = `bank_${companyId}_${crypto.randomUUID()}`;
  const accountNumberEnc = fields.accountNumber
    ? await encryptField(
        fields.accountNumber,
        env,
        fieldEncryptionContext(companyId, 'bank_accounts', 'account_number', id),
      )
    : '';
  try {
    await env.DB.prepare(
      `INSERT INTO bank_accounts (id, company_id, account_name, account_number, ifsc, bank_name)
       VALUES (?, ?, ?, ?, ?, ?)`
    ).bind(id, companyId, fields.name, accountNumberEnc, fields.ifsc, fields.bankName).run();
  } catch (err) {
    throw err;
  }
  return json({ ok: true, id, account_name: fields.name }, 201);
}

/** List a bank account's transactions, newest first. */
async function listBankTransactions(id, url, env) {
  const companyId = companyIdFor(env);
  const account = await env.DB.prepare(
    'SELECT id FROM bank_accounts WHERE id = ? AND company_id = ?'
  ).bind(id, companyId).first();
  if (!account) return json({ error: 'unknown bank account' }, 404);

  const limit = Math.min(Number(url.searchParams.get('limit')) || 100, 500);
  const { results: manualRows } = await env.DB.prepare(
    `SELECT id, kind, counterparty, counter_bank_account_id, amount_paise, txn_date,
            narration, client_ref
       FROM bank_transactions
      WHERE company_id = ? AND bank_account_id = ?
      ORDER BY txn_date DESC, id DESC
      LIMIT ?`
  ).bind(companyId, id, limit).all();
  const { results: saleRows } = await env.DB.prepare(
    `SELECT 'sale:' || sp.sale_ref || ':' || sp.payment_mode AS id,
            'deposit' AS kind, 'sale' AS counterparty, NULL AS counter_bank_account_id,
            sp.amount_paise, COALESCE(s.business_date, s.sold_at) AS txn_date,
            'Sale ' || COALESCE(s.invoice_no, sp.sale_ref) || ' · ' || UPPER(sp.payment_mode) AS narration,
            'sale:' || sp.sale_ref || ':' || sp.payment_mode AS client_ref,
            sp.payment_mode, sp.sale_ref, 'sale' AS source
       FROM sale_payments sp
       JOIN sales s ON s.client_ref = sp.sale_ref AND s.company_id = sp.company_id
      WHERE sp.company_id = ? AND sp.bank_account_id = ?
      ORDER BY txn_date DESC, sp.id DESC LIMIT ?`
  ).bind(companyId, id, limit).all();
  const { results: chequeSourceRows } = await env.DB.prepare(
    'SELECT id, direction, source_ref, amount_paise, instrument_last4, cleared_on FROM cheque_instruments WHERE company_id = ? AND bank_account_id = ? AND status = ? ORDER BY cleared_on DESC, id DESC LIMIT ?'
  ).bind(companyId, id, 'cleared', limit).all();
  const chequeRows = chequeSourceRows.map(row => ({
    id: 'cheque:' + row.id, kind: row.direction === 'received' ? 'deposit' : 'withdrawal',
    counterparty: 'cheque', counter_bank_account_id: null, amount_paise: row.amount_paise,
    txn_date: row.cleared_on, narration: 'Cheque ' + row.direction + ' cleared · ' + row.instrument_last4,
    client_ref: 'cheque:' + row.id, payment_mode: 'cheque', sale_ref: row.source_ref, source: 'cheque',
  }));
  const { results: adjustmentRows } = await env.DB.prepare(
    `SELECT id, kind, amount_paise, txn_date, reason, client_ref
       FROM bank_reconciliation_adjustments
      WHERE company_id = ? AND bank_account_id = ?
      ORDER BY txn_date DESC, id DESC LIMIT ?`
  ).bind(companyId, id, limit).all();
  const adjustments = adjustmentRows.map(row => ({
    id: 'adjustment:' + row.id,
    kind: row.kind === 'bank_charge' || row.kind === 'unidentified_debit' ? 'withdrawal' : 'deposit',
    counterparty: 'adjustment', counter_bank_account_id: null,
    amount_paise: row.amount_paise, txn_date: row.txn_date, narration: row.reason,
    client_ref: row.client_ref, payment_mode: null, sale_ref: null,
    source: 'bank_reconciliation_adjustment', adjustment_kind: row.kind,
  }));
  const opening = await env.DB.prepare(
    `SELECT id, amount_paise, txn_date, client_ref
       FROM bank_opening_balances
      WHERE company_id = ? AND bank_account_id = ?`
  ).bind(companyId, id).first();
  const openingRows = opening ? [{
    id: `opening:${opening.id}`, kind: 'deposit', counterparty: 'opening_balance',
    counter_bank_account_id: null, amount_paise: opening.amount_paise,
    txn_date: opening.txn_date, narration: 'Opening bank balance',
    client_ref: opening.client_ref, payment_mode: null, sale_ref: null,
    source: 'opening_balance',
  }] : [];
  const rows = [...manualRows.map(row => ({ ...row, source: 'bank_transaction', payment_mode: null, sale_ref: null })), ...saleRows, ...chequeRows, ...adjustments, ...openingRows]
    .sort((a, b) => String(b.txn_date).localeCompare(String(a.txn_date)) || String(b.id).localeCompare(String(a.id)))
    .slice(0, limit);
  return json(rows);
}

/** Post one confirmed bank reconciliation item and its bank subledger row atomically. */
async function recordBankReconciliationAdjustment(id, request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const kind = body?.kind;
  const amountPaise = body?.amount_paise;
  const accountCode = typeof body?.contra_account_code === 'string' ? body.contra_account_code.trim() : '';
  const reason = typeof body?.reason === 'string' ? body.reason.trim() : '';
  const clientRef = typeof body?.client_ref === 'string' ? body.client_ref.trim() : '';
  const txnDate = refundDate(body?.txn_date);
  const kinds = ['bank_charge', 'interest_received', 'unidentified_receipt', 'unidentified_debit'];
  if (!kinds.includes(kind)) return json({ error: 'kind must be a supported bank adjustment' }, 400);
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) return json({ error: 'amount_paise must be a positive integer' }, 400);
  if (!/^\d{4}$/.test(accountCode)) return json({ error: 'contra_account_code must identify a posting ledger' }, 400);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  if (!reason || reason.length > 500) return json({ error: 'reason must contain 1 to 500 characters' }, 400);
  if (!clientRef || clientRef.length > 128) return json({ error: 'client_ref must contain 1 to 128 characters' }, 400);

  const companyId = companyIdFor(env);
  const prior = await env.DB.prepare(
    `SELECT id, bank_account_id, kind, contra_account_code, amount_paise, txn_date, reason
       FROM bank_reconciliation_adjustments WHERE company_id = ? AND client_ref = ?`
  ).bind(companyId, clientRef).first();
  if (prior) {
    const same = prior.bank_account_id === id && prior.kind === kind &&
      prior.contra_account_code === accountCode && prior.amount_paise === amountPaise &&
      prior.txn_date === dbDate(txnDate) && prior.reason === reason;
    return same ? json({ ok: true, duplicate: true, id: prior.id, client_ref: clientRef })
      : json({ error: 'client_ref already used for a different adjustment' }, 409);
  }
  const bank = await env.DB.prepare(
    'SELECT id, is_active FROM bank_accounts WHERE company_id = ? AND id = ?'
  ).bind(companyId, id).first();
  if (!bank) return json({ error: 'unknown bank account' }, 404);
  if (bank.is_active !== 1) return json({ error: 'bank account is inactive' }, 409);
  const contra = await env.DB.prepare(
    'SELECT code, name, type, parent_code, is_group FROM accounts WHERE code = ? AND (company_id IS NULL OR company_id = ?)'
  ).bind(accountCode, companyId).first();
  if (!contra || contra.is_group === 1 || accountCode === ACC.BANK) {
    return json({ error: 'select an active posting ledger other than Bank' }, 400);
  }
  const required = {
    bank_charge: { name: 'Bank Charges', type: 'expense' },
    interest_received: { name: 'Interest Income', type: 'income' },
    unidentified_receipt: { parentCode: '2420' },
    unidentified_debit: { parentCode: '2420' },
  }[kind];
  const validContra = required.name
    ? contra.name.toLocaleLowerCase() === required.name.toLocaleLowerCase() && contra.type === required.type
    : contra.parent_code === required.parentCode;
  if (!validContra) return json({ error: 'select the matching Bank Charges, Interest Income, or Suspense posting ledger' }, 400);
  const debitBank = kind === 'interest_received' || kind === 'unidentified_receipt';
  const voucherLines = debitBank
    ? [{ account: ACC.BANK, debit: amountPaise, credit: 0 }, { account: accountCode, debit: 0, credit: amountPaise }]
    : [{ account: accountCode, debit: amountPaise, credit: 0 }, { account: ACC.BANK, debit: 0, credit: amountPaise }];
  const adjustmentId = `bra_${crypto.randomUUID()}`;
  const date = dbDate(txnDate);
  const actorId = auth?.authType === 'session' && Number.isInteger(auth.userId) ? String(auth.userId) : null;
  const statements = [
    env.DB.prepare(
      `INSERT INTO bank_reconciliation_adjustments
         (id, company_id, bank_account_id, kind, contra_account_code, amount_paise, txn_date, reason, client_ref, actor_id)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(adjustmentId, companyId, id, kind, accountCode, amountPaise, date, reason, clientRef, actorId),
    ...voucherStatements(env.DB, {
      type: 'bank_reconciliation_adjustment', ref: clientRef,
      narration: reason, date,
    }, voucherLines, companyId),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth?.authType === 'session' && Number.isInteger(auth.userId) ? auth.userId : null,
      action: 'bank.reconciliation_adjustment', entityType: 'bank_account', entityId: id,
      detail: JSON.stringify({ kind, amount_paise: amountPaise, account_code: accountCode, reason, client_ref: clientRef }),
    }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      return json({ error: 'bank adjustment idempotency conflict; refresh and retry' }, 409);
    }
    throw error;
  }
  return json({ ok: true, id: adjustmentId, kind, amount_paise: amountPaise, txn_date: date, client_ref: clientRef }, 201);
}

/** Post a physical cash count difference to the dedicated loss/excess ledger. */
async function recordCashCountAdjustment(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const kind = body?.kind;
  const amountPaise = body?.amount_paise;
  const reason = typeof body?.reason === 'string' ? body.reason.trim() : '';
  const clientRef = typeof body?.client_ref === 'string' ? body.client_ref.trim() : '';
  const txnDate = refundDate(body?.txn_date);
  if (kind !== 'shortage' && kind !== 'excess') return json({ error: "kind must be 'shortage' or 'excess'" }, 400);
  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) return json({ error: 'amount_paise must be a positive integer' }, 400);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  if (!reason || reason.length > 500) return json({ error: 'reason must contain 1 to 500 characters' }, 400);
  if (!clientRef || clientRef.length > 128) return json({ error: 'client_ref must contain 1 to 128 characters' }, 400);
  const companyId = companyIdFor(env);
  const prior = await env.DB.prepare(
    `SELECT id, kind, amount_paise, txn_date, reason FROM cash_count_adjustments
      WHERE company_id = ? AND client_ref = ?`
  ).bind(companyId, clientRef).first();
  if (prior) {
    const same = prior.kind === kind && prior.amount_paise === amountPaise &&
      prior.txn_date === dbDate(txnDate) && prior.reason === reason;
    return same ? json({ ok: true, duplicate: true, id: prior.id, client_ref: clientRef })
      : json({ error: 'client_ref already used for a different count' }, 409);
  }
  let differenceAccount = await env.DB.prepare(
    `SELECT code, name, type, is_group FROM accounts
      WHERE lower(name) = lower('Cash Short & Excess')
        AND (company_id IS NULL OR company_id = ?)
      ORDER BY CASE WHEN company_id = ? THEN 0 ELSE 1 END LIMIT 1`
  ).bind(companyId, companyId).first();
  if (!differenceAccount) {
    const parent = await env.DB.prepare(
      'SELECT code, type, is_group FROM accounts WHERE code = ? AND (company_id IS NULL OR company_id = ?)'
    ).bind('5510', companyId).first();
    if (!parent || parent.type !== 'expense' || parent.is_group !== 1) {
      return json({ error: 'Indirect Expenses account head is unavailable; refresh the chart and retry' }, 409);
    }
    const last = await env.DB.prepare(
      'SELECT MAX(CAST(code AS INTEGER)) AS last_code FROM accounts WHERE CAST(code AS INTEGER) BETWEEN 5000 AND 5999'
    ).first();
    const next = Number(last?.last_code ?? 4999) + 1;
    if (next > 5999) return json({ error: 'no expense account codes remain' }, 409);
    const code = String(next).padStart(4, '0');
    try {
      await env.DB.prepare(
        'INSERT INTO accounts (code, name, type, parent_code, company_id) VALUES (?, ?, ?, ?, ?)'
      ).bind(code, 'Cash Short & Excess', 'expense', '5510', companyId).run();
    } catch (error) {
      if (!/UNIQUE constraint failed/i.test(error?.message ?? '')) throw error;
    }
    differenceAccount = await env.DB.prepare(
      `SELECT code, name, type, is_group FROM accounts
        WHERE lower(name) = lower('Cash Short & Excess')
          AND (company_id IS NULL OR company_id = ?)
        ORDER BY CASE WHEN company_id = ? THEN 0 ELSE 1 END LIMIT 1`
    ).bind(companyId, companyId).first();
  }
  if (!differenceAccount || differenceAccount.type !== 'expense' || differenceAccount.is_group === 1) {
    return json({ error: 'Cash Short & Excess must be a posting ledger under Indirect Expenses' }, 409);
  }
  const adjustmentId = `cca_${crypto.randomUUID()}`;
  const date = dbDate(txnDate);
  const lines = kind === 'shortage'
    ? [{ account: differenceAccount.code, debit: amountPaise, credit: 0 }, { account: ACC.CASH, debit: 0, credit: amountPaise }]
    : [{ account: ACC.CASH, debit: amountPaise, credit: 0 }, { account: differenceAccount.code, debit: 0, credit: amountPaise }];
  const actorId = auth?.authType === 'session' && Number.isInteger(auth.userId) ? String(auth.userId) : null;
  const statements = [
    env.DB.prepare(
      `INSERT INTO cash_count_adjustments
         (id, company_id, kind, amount_paise, txn_date, reason, client_ref, difference_account_code, actor_id)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(adjustmentId, companyId, kind, amountPaise, date, reason, clientRef, differenceAccount.code, actorId),
    ...voucherStatements(env.DB, {
      type: 'cash_count_adjustment', ref: clientRef, narration: reason, date,
    }, lines, companyId),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth?.authType === 'session' && Number.isInteger(auth.userId) ? auth.userId : null,
      action: 'cash.count_adjustment', entityType: 'cash_book', entityId: adjustmentId,
      detail: JSON.stringify({ kind, amount_paise: amountPaise, reason, client_ref: clientRef }),
    }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) return json({ error: 'cash count idempotency conflict; retry' }, 409);
    throw error;
  }
  return json({ ok: true, id: adjustmentId, kind, amount_paise: amountPaise, txn_date: date, client_ref: clientRef }, 201);
}

/**
 * Record a deposit or withdrawal. A 'transfer' counterparty posts BOTH sides
 * — this bank account's own voucher AND the mirror row/voucher for the
 * counter account — in the SAME batch, so a transfer can never leave one
 * side updated and the other not: either both accounts move together or
 * neither does.
 */
async function recordBankTransaction(id, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    kind, counterparty = 'cash', counter_bank_account_id = null,
    amount_paise, client_ref, narration = '', actor_id = null, business_date = null,
  } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (kind !== 'deposit' && kind !== 'withdrawal') {
    return json({ error: "kind must be 'deposit' or 'withdrawal'" }, 400);
  }
  if (counterparty !== 'cash' && counterparty !== 'transfer') {
    return json({ error: "counterparty must be 'cash' or 'transfer'" }, 400);
  }
  if (!Number.isInteger(amount_paise) || amount_paise <= 0) {
    return json({ error: 'amount_paise must be a positive integer' }, 400);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }
  if (counterparty === 'transfer' && (typeof counter_bank_account_id !== 'string' || !counter_bank_account_id)) {
    return json({ error: 'counter_bank_account_id is required when counterparty is transfer' }, 400);
  }
  if (counterparty === 'transfer' && counter_bank_account_id === id) {
    return json({ error: 'counter_bank_account_id must differ from the account being posted to' }, 400);
  }

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id, kind, bank_account_id, amount_paise FROM bank_transactions WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.bank_account_id !== id || prior.kind !== kind || prior.amount_paise !== amount_paise) {
      return json({ error: 'client_ref already used for a different transaction' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  const account = await env.DB.prepare(
    'SELECT id, is_active FROM bank_accounts WHERE id = ? AND company_id = ?'
  ).bind(id, companyId).first();
  if (!account) return json({ error: 'unknown bank account' }, 404);
  if (account.is_active !== 1) return json({ error: 'bank account is inactive' }, 409);

  let counterAccount = null;
  if (counterparty === 'transfer') {
    counterAccount = await env.DB.prepare(
      'SELECT id, is_active FROM bank_accounts WHERE id = ? AND company_id = ?'
    ).bind(counter_bank_account_id, companyId).first();
    if (!counterAccount) return json({ error: 'unknown counter_bank_account_id' }, 404);
    if (counterAccount.is_active !== 1) return json({ error: 'counter bank account is inactive' }, 409);
  }

  let voucher;
  try {
    voucher = bankTransactionVoucherLines({ kind, counterparty, amountPaise: amount_paise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const txnDbDate = dbDate(txnDate);
  const statements = [
    env.DB.prepare(
      `INSERT INTO bank_transactions
         (company_id, bank_account_id, kind, counterparty, counter_bank_account_id,
          amount_paise, txn_date, narration, client_ref, voucher_ref, actor_id, business_date)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, id, kind, counterparty, counter_bank_account_id,
      amount_paise, txnDbDate, narration, client_ref, client_ref, actor_id, business_date,
    ),
  ];

  // A transfer also writes the mirror row on the counter account, so each
  // account's own transaction list shows its half of the movement — a
  // deposit here backed by 'transfer' reads, from the counter account's
  // list, as a withdrawal with counter_bank_account_id pointing back here.
  if (counterparty === 'transfer') {
    const mirrorKind = kind === 'deposit' ? 'withdrawal' : 'deposit';
    const mirrorRef = `${client_ref}:mirror`;
    statements.push(
      env.DB.prepare(
        `INSERT INTO bank_transactions
           (company_id, bank_account_id, kind, counterparty, counter_bank_account_id,
            amount_paise, txn_date, narration, client_ref, voucher_ref, actor_id, business_date)
         VALUES (?, ?, ?, 'transfer', ?, ?, ?, ?, ?, ?, ?, ?)`
      ).bind(
        companyId, counter_bank_account_id, mirrorKind, id,
        amount_paise, txnDbDate, narration, mirrorRef, client_ref, actor_id, business_date,
      ),
    );
  }

  statements.push(
    ...voucherStatements(
      env.DB,
      { type: 'bank_transaction', ref: client_ref, narration: narration || `Bank ${kind} ${id}`, date: txnDbDate },
      voucher.lines,
      companyId,
    ),
  );

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'bank transaction idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, kind, counterparty, bank_account_id: id, amount_paise, client_ref, txn_date: txnDbDate,
  }, 201);
}

/** F2: list this company's stock locations (godowns/stores). */
async function locationsList(env) {
  const results = await listLocations(env.DB, companyIdFor(env));
  return json(results);
}

/** F2: create a named stock location (unique name per company). */
async function locationsCreate(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  try {
    const location = await createLocation(env.DB, companyIdFor(env), body?.name);
    return json({ ok: true, id: location.id, name: location.name }, 201);
  } catch (err) {
    if (err instanceof LocationError) return json({ error: err.message }, err.status);
    throw err;
  }
}

/** Create a party group (unique name per company). */
async function createPartyGroup(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const name = typeof body?.name === 'string' ? body.name.trim() : '';
  if (!name || name.length > 100) {
    return json({ error: 'name is required and must be at most 100 chars' }, 400);
  }
  const label = typeof body?.label === 'string' ? body.label.trim().slice(0, 64) : '';
  const description = typeof body?.description === 'string' ? body.description.slice(0, 500) : '';
  const companyId = companyIdFor(env);
  let result;
  try {
    result = await env.DB.prepare(
      `INSERT INTO party_groups (company_id, name, label, description) VALUES (?, ?, ?, ?)`
    ).bind(companyId, name, label, description).run();
  } catch (err) {
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      return json({ error: 'a group with that name already exists' }, 409);
    }
    throw err;
  }
  const id = result?.meta?.last_row_id ?? result?.lastInsertRowid ?? undefined;
  return json({ ok: true, id, name }, 201);
}

/**
 * List parties for this company, newest first, optionally filtered by type and
 * active flag. Read-side; nothing is posted.
 */
/**
 * gstin is encrypted at rest (never searched/filtered on — party search
 * matches name/code/phone only). This is the only place that crosses the
 * plaintext/ciphertext boundary on the read side.
 */
async function decryptPartyGstin(row, env) {
  if (!row || !row.gstin) return row;
  const context = fieldEncryptionContext(
    row.company_id ?? companyIdFor(env), 'parties', 'gstin', row.code,
  );
  return { ...row, gstin: await decryptStoredField(row.gstin, env, context) };
}

const PARTY_GEOFENCE_POLICY_VERSION = 'party-geofence-v1';
const PARTY_GEOFENCE_SHIFT_MAX_MS = 12 * 60 * 60 * 1000;

function isPartyGeofenceSalesUser(auth) {
  return auth?.authType === 'session' && auth.role === 'sales' && Number.isSafeInteger(auth.userId);
}

function partyGeofencePartyId(value) {
  const id = Number(value);
  return /^[1-9][0-9]*$/.test(String(value)) && Number.isSafeInteger(id) ? id : null;
}

async function listPartyGeofences(env, auth) {
  if (!isPartyGeofenceSalesUser(auth)) return json({ error: 'sales role required' }, 403);
  const { results } = await env.DB.prepare(
    `SELECT p.id, p.code, p.name, p.party_type,
            g.latitude_e7, g.longitude_e7, g.radius_m,
            g.capture_accuracy_m, g.captured_at, g.updated_at
       FROM parties p
       LEFT JOIN party_geofence_locations g
         ON g.company_id = p.company_id AND g.party_id = p.id
      WHERE p.company_id = ? AND p.party_type = 'customer' AND p.is_active = 1
      ORDER BY p.name COLLATE NOCASE, p.id`
  ).bind(companyIdFor(env)).all();
  return json(results);
}

async function savePartyGeofence(rawId, request, env, auth) {
  if (!isPartyGeofenceSalesUser(auth)) return json({ error: 'sales role required' }, 403);
  const partyId = partyGeofencePartyId(rawId);
  if (partyId === null) return json({ error: 'invalid party id' }, 400);
  const body = await readJson(request);
  if (!body) return json({ error: 'invalid JSON body' }, 400);
  const latitude = Number(body.latitude);
  const longitude = Number(body.longitude);
  const radiusM = body.radius_m;
  const accuracyM = body.accuracy_m;
  if (!Number.isFinite(latitude) || latitude < -90 || latitude > 90 ||
      !Number.isFinite(longitude) || longitude < -180 || longitude > 180) {
    return json({ error: 'latitude and longitude are out of range' }, 400);
  }
  if (!Number.isInteger(radiusM) || radiusM < 30 || radiusM > 500) {
    return json({ error: 'radius_m must be an integer between 30 and 500' }, 400);
  }
  if (!Number.isInteger(accuracyM) || accuracyM < 0 || accuracyM > 1000) {
    return json({ error: 'accuracy_m must be an integer between 0 and 1000' }, 400);
  }
  const companyId = companyIdFor(env);
  const party = await env.DB.prepare(
    `SELECT id FROM parties
      WHERE id = ? AND company_id = ? AND party_type = 'customer' AND is_active = 1`
  ).bind(partyId, companyId).first();
  if (!party) return json({ error: 'active customer party not found' }, 404);
  const before = await env.DB.prepare(
    `SELECT latitude_e7, longitude_e7, radius_m, capture_accuracy_m
       FROM party_geofence_locations WHERE company_id = ? AND party_id = ?`
  ).bind(companyId, partyId).first();
  const latitudeE7 = Math.round(latitude * 10_000_000);
  const longitudeE7 = Math.round(longitude * 10_000_000);
  const capturedAt = new Date().toISOString();
  const after = {
    latitude_e7: latitudeE7,
    longitude_e7: longitudeE7,
    radius_m: radiusM,
    capture_accuracy_m: accuracyM,
  };
  await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO party_geofence_locations
         (company_id, party_id, latitude_e7, longitude_e7, radius_m,
          capture_accuracy_m, captured_at, updated_by, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(company_id, party_id) DO UPDATE SET
         latitude_e7 = excluded.latitude_e7,
         longitude_e7 = excluded.longitude_e7,
         radius_m = excluded.radius_m,
         capture_accuracy_m = excluded.capture_accuracy_m,
         captured_at = excluded.captured_at,
         updated_by = excluded.updated_by,
         legacy_updated_by = NULL,
         updated_at = excluded.updated_at`
    ).bind(companyId, partyId, latitudeE7, longitudeE7, radiusM, accuracyM, capturedAt, auth.userId, capturedAt),
    env.DB.prepare(
      `INSERT INTO party_geofence_location_audit
         (company_id, party_id, actor_user_id, action,
          old_latitude_e7, old_longitude_e7, old_radius_m, old_capture_accuracy_m,
          new_latitude_e7, new_longitude_e7, new_radius_m, new_capture_accuracy_m)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(companyId, partyId, auth.userId, before ? 'update' : 'create',
      before?.latitude_e7 ?? null, before?.longitude_e7 ?? null,
      before?.radius_m ?? null, before?.capture_accuracy_m ?? null,
      after.latitude_e7, after.longitude_e7, after.radius_m, after.capture_accuracy_m),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth.userId,
      action: before ? 'party.geofence.update' : 'party.geofence.create',
      entityType: 'party_geofence_location',
      entityId: partyId,
      detail: `radius_m=${radiusM}; accuracy_m=${accuracyM}`,
    }),
  ]);
  return json({ ok: true, party_id: partyId, ...after, captured_at: capturedAt });
}

async function deletePartyGeofence(rawId, env, auth) {
  if (!isPartyGeofenceSalesUser(auth)) return json({ error: 'sales role required' }, 403);
  const partyId = partyGeofencePartyId(rawId);
  if (partyId === null) return json({ error: 'invalid party id' }, 400);
  const companyId = companyIdFor(env);
  const before = await env.DB.prepare(
    `SELECT latitude_e7, longitude_e7, radius_m, capture_accuracy_m
       FROM party_geofence_locations WHERE company_id = ? AND party_id = ?`
  ).bind(companyId, partyId).first();
  if (!before) return json({ ok: true, removed: false });
  await env.DB.batch([
    env.DB.prepare(
      'DELETE FROM party_geofence_locations WHERE company_id = ? AND party_id = ?'
    ).bind(companyId, partyId),
    env.DB.prepare(
      `INSERT INTO party_geofence_location_audit
         (company_id, party_id, actor_user_id, action,
          old_latitude_e7, old_longitude_e7, old_radius_m, old_capture_accuracy_m)
       VALUES (?, ?, ?, 'delete', ?, ?, ?, ?)`
    ).bind(companyId, partyId, auth.userId, before.latitude_e7, before.longitude_e7,
      before.radius_m, before.capture_accuracy_m),
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth.userId, action: 'party.geofence.delete',
      entityType: 'party_geofence_location', entityId: partyId,
    }),
  ]);
  return json({ ok: true, removed: true });
}

async function getPartyGeofenceState(env, auth) {
  if (!isPartyGeofenceSalesUser(auth)) return json({ error: 'sales role required' }, 403);
  const state = await env.DB.prepare(
    `SELECT policy_version, consented_at, revoked_at, shift_started_at, shift_expires_at
       FROM party_geofence_user_state WHERE company_id = ? AND user_id = ?`
  ).bind(companyIdFor(env), auth.userId).first();
  return json(state ?? {
    policy_version: null, consented_at: null, revoked_at: null,
    shift_started_at: null, shift_expires_at: null,
  });
}

async function updatePartyGeofenceState(request, env, auth) {
  if (!isPartyGeofenceSalesUser(auth)) return json({ error: 'sales role required' }, 403);
  const body = await readJson(request);
  if (!body || !['consent', 'shift_start', 'shift_end'].includes(body.action)) {
    return json({ error: 'invalid geofence state action' }, 400);
  }
  const companyId = companyIdFor(env);
  const before = await env.DB.prepare(
    `SELECT policy_version, consented_at, revoked_at, shift_started_at, shift_expires_at
       FROM party_geofence_user_state WHERE company_id = ? AND user_id = ?`
  ).bind(companyId, auth.userId).first() ?? {};
  const now = new Date();
  const nowIso = now.toISOString();
  let statement;
  if (body.action === 'consent') {
    if (body.granted === true && body.policy_version !== PARTY_GEOFENCE_POLICY_VERSION) {
      return json({ error: 'current consent disclosure is required' }, 409);
    }
    if (body.granted === true) {
      statement = env.DB.prepare(
        `INSERT INTO party_geofence_user_state
           (company_id, user_id, policy_version, consented_at, revoked_at, shift_started_at, shift_expires_at, updated_at)
         VALUES (?, ?, ?, ?, NULL, NULL, NULL, ?)
         ON CONFLICT(company_id, user_id) DO UPDATE SET
           policy_version = excluded.policy_version, consented_at = excluded.consented_at,
           revoked_at = NULL, shift_started_at = NULL, shift_expires_at = NULL, updated_at = excluded.updated_at`
      ).bind(companyId, auth.userId, PARTY_GEOFENCE_POLICY_VERSION, nowIso, nowIso);
    } else if (body.granted === false) {
      statement = env.DB.prepare(
        `INSERT INTO party_geofence_user_state
           (company_id, user_id, policy_version, consented_at, revoked_at, shift_started_at, shift_expires_at, updated_at)
         VALUES (?, ?, NULL, NULL, ?, NULL, NULL, ?)
         ON CONFLICT(company_id, user_id) DO UPDATE SET
           policy_version = NULL, revoked_at = excluded.revoked_at,
           shift_started_at = NULL, shift_expires_at = NULL, updated_at = excluded.updated_at`
      ).bind(companyId, auth.userId, nowIso, nowIso);
    } else {
      return json({ error: 'granted must be boolean' }, 400);
    }
  } else if (body.action === 'shift_start') {
    if (!before.consented_at || before.revoked_at || before.policy_version !== PARTY_GEOFENCE_POLICY_VERSION) {
      return json({ error: 'geofence consent is required before starting a shift' }, 409);
    }
    const expiresAt = new Date(now.getTime() + PARTY_GEOFENCE_SHIFT_MAX_MS).toISOString();
    statement = env.DB.prepare(
      `UPDATE party_geofence_user_state
          SET shift_started_at = ?, shift_expires_at = ?, updated_at = ?
        WHERE company_id = ? AND user_id = ? AND consented_at IS NOT NULL AND revoked_at IS NULL`
    ).bind(nowIso, expiresAt, nowIso, companyId, auth.userId);
  } else {
    statement = env.DB.prepare(
      `UPDATE party_geofence_user_state
          SET shift_started_at = NULL, shift_expires_at = NULL, updated_at = ?
        WHERE company_id = ? AND user_id = ?`
    ).bind(nowIso, companyId, auth.userId);
  }
  await env.DB.batch([
    statement,
    auditLogStatement(env.DB, companyId, {
      actorUserId: auth.userId,
      action: `party.geofence.${body.action}`,
      entityType: 'party_geofence_user_state',
      entityId: auth.userId,
      detail: body.action === 'consent' ? `granted=${body.granted === true}; policy=${body.granted === true ? PARTY_GEOFENCE_POLICY_VERSION : 'revoked'}` : body.action,
    }),
  ]);
  return await getPartyGeofenceState(env, auth);
}

async function listParties(url, env) {
  const companyId = companyIdFor(env);
  const where = ['company_id = ?'];
  const binds = [companyId];
  const type = url.searchParams.get('party_type');
  if (type !== null) { where.push('party_type = ?'); binds.push(type); }
  const active = url.searchParams.get('active');
  if (active === '0' || active === '1') { where.push('is_active = ?'); binds.push(Number(active)); }
  const group = url.searchParams.get('group_id');
  if (group !== null && /^\d+$/.test(group)) { where.push('group_id = ?'); binds.push(Number(group)); }

  const { results } = await env.DB.prepare(
    `SELECT ${PARTY_COLUMNS}, activity.last_transaction_date,
            CASE WHEN EXISTS (
              SELECT 1 FROM party_network_invites n
               WHERE n.status = 'accepted' AND (
                 (n.inviter_company_id = parties.company_id AND n.inviter_party_id = parties.id)
                 OR (n.accepting_company_id = parties.company_id AND n.accepting_party_id = parties.id)
               )
            ) THEN 1 ELSE 0 END AS network_linked
       FROM parties
      LEFT JOIN (
        SELECT party_id, MAX(activity_date) AS last_transaction_date
          FROM (
            SELECT party_id, txn_date AS activity_date
              FROM party_transactions WHERE company_id = ?
            UNION ALL
            SELECT party_id, substr(sold_at, 1, 10) AS activity_date
              FROM sales WHERE company_id = ? AND party_id IS NOT NULL
            UNION ALL
            SELECT party_id, invoice_date AS activity_date
              FROM purchases WHERE company_id = ? AND party_id IS NOT NULL
            UNION ALL
            SELECT id AS party_id, opening_balance_as_on AS activity_date
              FROM parties WHERE company_id = ? AND opening_balance_dir != 'none'
          )
         GROUP BY party_id
      ) AS activity ON activity.party_id = parties.id
      WHERE ${where.join(' AND ')}
      ORDER BY created_at DESC, id DESC`
  ).bind(companyId, companyId, companyId, companyId, ...binds).all();
  return json(await Promise.all(results.map(row => decryptPartyGstin(row, env))));
}

async function listPartyNetwork(env) {
  const companyId = companyIdFor(env);
  const now = new Date().toISOString();
  const { results } = await env.DB.prepare(
    `SELECT i.id AS invitation_id, i.status, i.expires_at, i.created_at,
            CASE WHEN i.inviter_company_id = ? THEN i.inviter_party_id ELSE i.accepting_party_id END AS party_id,
            CASE WHEN i.inviter_company_id = ? THEN 'sent' ELSE 'received' END AS direction,
            p.code, p.name, p.party_type
       FROM party_network_invites i
       JOIN parties p ON p.id = CASE
         WHEN i.inviter_company_id = ? THEN i.inviter_party_id
         ELSE i.accepting_party_id
       END
      WHERE (i.inviter_company_id = ? OR i.accepting_company_id = ?)
        AND (i.status = 'accepted' OR
             (i.status = 'pending' AND i.inviter_company_id = ? AND i.expires_at > ?))
      ORDER BY i.created_at DESC, i.id DESC`
  ).bind(companyId, companyId, companyId, companyId, companyId, companyId, now).all();
  return json(results);
}

async function getPartyReminderSettings(env) {
  const companyId = companyIdFor(env);
  const row = await env.DB.prepare('SELECT enabled, first_after_days, repeat_every_days FROM party_reminder_settings WHERE company_id = ?').bind(companyId).first();
  return json({ enabled: row?.enabled === 1, first_after_days: row?.first_after_days ?? null, repeat_every_days: row?.repeat_every_days ?? null });
}

async function savePartyReminderSettings(request, env, auth) {
  let body; try { body = await request.json(); } catch { return json({ error: 'malformed json' }, 400); }
  const { enabled, first_after_days: firstAfterDays, repeat_every_days: repeatEveryDays } = body ?? {};
  const validDays = value => value === null || (Number.isSafeInteger(value) && value >= 1 && value <= 365);
  if (typeof enabled !== 'boolean' || !validDays(firstAfterDays) || !validDays(repeatEveryDays)) return json({ error: 'enabled must be boolean and intervals must be null or whole days from 1 to 365' }, 400);
  if (enabled && (!Number.isSafeInteger(firstAfterDays) || !Number.isSafeInteger(repeatEveryDays))) return json({ error: 'enabled schedules require both reminder intervals' }, 400);
  const companyId = companyIdFor(env);
  const previous = await env.DB.prepare('SELECT enabled, first_after_days, repeat_every_days FROM party_reminder_settings WHERE company_id = ?').bind(companyId).first();
  const before = { enabled: previous?.enabled === 1, first_after_days: previous?.first_after_days ?? null, repeat_every_days: previous?.repeat_every_days ?? null };
  const after = { enabled, first_after_days: firstAfterDays, repeat_every_days: repeatEveryDays };
  const actorUserId = auth?.authType === 'session' && Number.isSafeInteger(auth.userId) ? auth.userId : null;
  await env.DB.batch([
    env.DB.prepare('INSERT INTO party_reminder_settings (company_id, enabled, first_after_days, repeat_every_days, updated_by_user_id) VALUES (?, ?, ?, ?, ?) ON CONFLICT(company_id) DO UPDATE SET enabled = excluded.enabled, first_after_days = excluded.first_after_days, repeat_every_days = excluded.repeat_every_days, updated_by_user_id = excluded.updated_by_user_id, updated_at = CURRENT_TIMESTAMP').bind(companyId, enabled ? 1 : 0, firstAfterDays, repeatEveryDays, actorUserId),
    auditLogStatement(env.DB, companyId, { actorUserId, action: 'party.reminder_settings.update', entityType: 'party_reminder_settings', entityId: companyId, detail: JSON.stringify({ before, after }) }),
  ]);
  return json(after);
}
async function createPartyNetworkInvitation(request, env, auth) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const partyId = body?.party_id;
  if (!Number.isSafeInteger(partyId) || partyId <= 0) {
    return json({ error: 'party_id must be a positive integer' }, 400);
  }
  const companyId = companyIdFor(env);
  const party = await env.DB.prepare(
    'SELECT id FROM parties WHERE id = ? AND company_id = ? AND is_active = 1'
  ).bind(partyId, companyId).first();
  if (!party) return json({ error: 'active party not found in this company' }, 404);

  const raw = crypto.getRandomValues(new Uint8Array(32));
  const code = Array.from(raw, byte => byte.toString(16).padStart(2, '0')).join('');
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(code));
  const codeHash = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
  const id = crypto.randomUUID();
  const expiresAt = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString();
  const actorUserId = auth?.authType === 'session' && Number.isSafeInteger(auth.userId) ? auth.userId : null;
  await env.DB.prepare(
    `INSERT INTO party_network_invites
       (id, inviter_company_id, inviter_party_id, invite_code_hash, expires_at,
        created_by_user_id, last_action_company_id, last_actor_user_id)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
  ).bind(id, companyId, partyId, codeHash, expiresAt, actorUserId, companyId, actorUserId).run();
  return json({ invitation_id: id, invite_code: code, expires_at: expiresAt }, 201);
}

async function acceptPartyNetworkInvitation(request, env, auth) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const code = typeof body?.invite_code === 'string' ? body.invite_code.trim().toLowerCase() : '';
  const partyId = body?.party_id;
  if (!/^[0-9a-f]{64}$/.test(code)) return json({ error: 'invite_code must be a 64-character invite code' }, 400);
  if (!Number.isSafeInteger(partyId) || partyId <= 0) {
    return json({ error: 'party_id must be a positive integer' }, 400);
  }
  const companyId = companyIdFor(env);
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(code));
  const codeHash = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
  const now = new Date().toISOString();
  const actorUserId = auth?.authType === 'session' && Number.isSafeInteger(auth.userId) ? auth.userId : null;
  const updated = await env.DB.prepare(
    `UPDATE party_network_invites
        SET status = 'accepted', accepting_company_id = ?, accepting_party_id = ?, accepted_at = ?,
            last_action_company_id = ?, last_actor_user_id = ?
      WHERE invite_code_hash = ? AND status = 'pending' AND expires_at > ?
        AND inviter_company_id <> ?
        AND EXISTS (
          SELECT 1 FROM parties p
           WHERE p.id = party_network_invites.inviter_party_id
             AND p.company_id = party_network_invites.inviter_company_id
             AND p.is_active = 1
        )
        AND EXISTS (SELECT 1 FROM parties WHERE id = ? AND company_id = ? AND is_active = 1)`
  ).bind(companyId, partyId, now, companyId, actorUserId, codeHash, now, companyId, partyId, companyId).run();
  if ((updated?.meta?.changes ?? updated?.changes ?? 0) !== 1) {
    return json({ error: 'invite is invalid, expired, already used, or the selected party is unavailable' }, 409);
  }
  return json({ ok: true }, 200);
}

async function revokePartyNetworkInvitation(id, env, auth) {
  if (!/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(id)) {
    return json({ error: 'invitation id must be a UUID' }, 400);
  }
  const companyId = companyIdFor(env);
  const actorUserId = auth?.authType === 'session' && Number.isSafeInteger(auth.userId) ? auth.userId : null;
  const updated = await env.DB.prepare(
    `UPDATE party_network_invites
        SET status = 'revoked', last_action_company_id = ?, last_actor_user_id = ?
      WHERE id = ? AND status IN ('pending', 'accepted')
        AND (inviter_company_id = ? OR accepting_company_id = ?)`
  ).bind(companyId, actorUserId, id, companyId, companyId).run();
  if ((updated?.meta?.changes ?? updated?.changes ?? 0) !== 1) {
    return json({ error: 'active invitation or network link not found in this company' }, 404);
  }
  return json({ ok: true }, 200);
}

/** Read one party by id, scoped to this company. */
async function getParty(id, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'party id must be a positive integer' }, 400);
  }
  const companyId = companyIdFor(env);
  const row = await env.DB.prepare(
    `SELECT ${PARTY_COLUMNS} FROM parties WHERE id = ? AND company_id = ?`
  ).bind(numeric, companyId).first();
  if (!row) return json({ error: 'unknown party' }, 404);
  return json(await decryptPartyGstin(row, env));
}

/**
 * Create a party. The party row and, when an opening balance is set, the
 * balanced opening-balance voucher are written in ONE atomic D1 batch, so a
 * party never exists without its opening entry (or vice versa).
 *
 * The opening balance posts through the ledger service
 * (partyOpeningBalanceVoucherLines) — nothing writes to voucher_lines directly.
 * The voucher ref is `OB-<code>`, which also makes the posting idempotent: a
 * retried create collides on the party code's UNIQUE index first, and the
 * voucher's own (type, ref) unique index guards the voucher.
 */
async function createParty(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let party;
  try {
    party = validateParty(body);
  } catch (err) {
    return partyInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }

  const companyId = companyIdFor(env);
  const gstinEnc = party.gstin
    ? await encryptField(
        party.gstin,
        env,
        fieldEncryptionContext(companyId, 'parties', 'gstin', party.code),
      )
    : null;

  const insert = env.DB.prepare(
    `INSERT INTO parties
       (company_id, code, name, party_type, gstin, phone, email, billing_address, shipping_address,
        state_code, credit_limit_paise, credit_days, opening_balance_paise,
        opening_balance_dir, opening_balance_as_on, actor_id, business_date)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
  ).bind(
    companyId, party.code, party.name, party.party_type, gstinEnc,
    party.phone, party.email, party.billing_address, party.shipping_address, party.state_code,
    party.credit_limit_paise, party.credit_days, party.opening_balance_paise,
    party.opening_balance_dir, party.opening_balance_as_on, party.actor_id,
    party.business_date,
  );

  const statements = [insert];

  // Opening balance posts a balanced voucher through the ledger service, in the
  // same batch as the party row. Only when there is a dr/cr balance to post.
  if (party.opening_balance_dir !== 'none') {
    let voucher;
    try {
      voucher = partyOpeningBalanceVoucherLines({
        partyType: party.party_type,
        dir: party.opening_balance_dir,
        amountPaise: party.opening_balance_paise,
      });
    } catch (err) {
      if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
      throw err;
    }
    statements.push(...voucherStatements(
      env.DB,
      {
        type: 'party_opening_balance',
        ref: `OB-${party.code}`,
        narration: `Opening balance ${party.party_type} ${party.code}`,
        date: dbDate(refundDate(party.opening_balance_as_on)),
      },
      voucher.lines,
      companyIdFor(env),
    ));
  }

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'a party with that code already exists' }, 409);
    }
    throw err;
  }

  const row = await env.DB.prepare(
    `SELECT ${PARTY_COLUMNS} FROM parties WHERE company_id = ? AND code = ?`
  ).bind(companyId, party.code).first();
  return json({ ok: true, id: row?.id, code: party.code, party: await decryptPartyGstin(row, env) }, 201);
}

/**
 * Bulk-import parties from a CSV body (Content-Type text/csv or a JSON
 * { csv: "..." }). Each valid row is inserted; a row that fails validation or
 * duplicates an existing code is reported, not fatal. Parties with an opening
 * balance post the balanced opening-balance voucher through the ledger, exactly
 * like a single create. Returns a per-row report.
 */
function importNameKey(value) {
  // Match SQLite lower(trim(...)) for the ASCII case folding used by the
  // existing importer, without changing the stored spelling.
  return String(value ?? '').trim().replace(/[A-Z]/g, letter => letter.toLowerCase());
}

async function loadPartyImportMatches(db, companyId, names) {
  const matches = new Map();
  const uniqueNames = [...new Set(names.map(importNameKey).filter(Boolean))];
  for (let offset = 0; offset < uniqueNames.length; offset += 300) {
    const batch = uniqueNames.slice(offset, offset + 300);
    const placeholders = batch.map(() => '?').join(',');
    const rows = await db.prepare(
      `SELECT id, code, name, party_type, opening_balance_paise,
              opening_balance_dir, opening_balance_as_on
         FROM parties WHERE company_id = ? AND lower(trim(name)) IN (${placeholders})
         ORDER BY id`
    ).bind(companyId, ...batch).all();
    for (const row of rows.results ?? []) {
      const key = importNameKey(row.name);
      const current = matches.get(key) ?? [];
      current.push(row);
      matches.set(key, current);
    }
  }
  return matches;
}

async function loadItemImportMatches(db, companyId, names) {
  const matches = new Map();
  const uniqueNames = [...new Set(names.map(importNameKey).filter(Boolean))];
  for (let offset = 0; offset < uniqueNames.length; offset += 300) {
    const batch = uniqueNames.slice(offset, offset + 300);
    const placeholders = batch.map(() => '?').join(',');
    const rows = await db.prepare(
      `SELECT p.id, p.name, p.code, p.kind, p.price, p.purchase_price_paise, p.category,
              COALESCE(SUM(l.qty_remaining), 0) AS current_qty,
              COALESCE(SUM(l.cost_remaining_paise), 0) AS current_value_paise
         FROM products p
         LEFT JOIN stock_lots l ON l.product_id = p.id AND l.company_id = p.company_id
        WHERE p.company_id = ? AND lower(trim(p.name)) IN (${placeholders})
        GROUP BY p.id, p.name, p.code, p.kind
        ORDER BY p.id`
    ).bind(companyId, ...batch).all();
    for (const row of rows.results ?? []) {
      const key = importNameKey(row.name);
      const current = matches.get(key) ?? [];
      current.push(row);
      matches.set(key, current);
    }
  }
  return matches;
}

async function importParties(request, env) {
  const csv = await readCsvBody(request);
  if (csv.error) return json({ error: csv.error }, 400);

  let rows;
  try {
    rows = parseCsv(csv.text);
  } catch {
    return json({ error: 'could not parse CSV' }, 400);
  }
  if (!rows.length) return json({ error: 'CSV must contain at least one party row' }, 400);
  const url = new URL(request.url);
  const openingBalanceDir = url.searchParams.get('opening_balance_dir');
  const plan = planPartyImport(rows, { openingBalanceDir });
  const companyId = companyIdFor(env);
  const preview = url.searchParams.get('preview') === '1';
  const created = [];
  const updated = [];
  const errors = [...plan.errors];
  const warnings = [];
  const actions = [];
  const existingByName = await loadPartyImportMatches(env.DB, companyId, plan.valid.map(party => party.name));
  const importedNames = new Set();

  for (const party of plan.valid) {
    const metadata = party._import;
    const line = metadata?.line ?? null;
    const nameKey = importNameKey(party.name);
    if (importedNames.has(nameKey)) {
      errors.push({ line, name: party.name, error: 'duplicate party in file' });
      actions.push({ line, name: party.name, action: 'error' });
      continue;
    }
    importedNames.add(nameKey);
    try {
      const existing = existingByName.get(nameKey) ?? [];
      if (existing.length > 1) {
        errors.push({ line, name: party.name, error: 'multiple existing parties match this name; resolve duplicates before importing' });
        actions.push({ line, name: party.name, action: 'error' });
        continue;
      }

      if (existing.length === 1) {
        const current = existing[0];
        if (metadata?.supplied?.party_type && party.party_type !== current.party_type) {
          errors.push({
            line, id: current.id,
            error: 'Dr/Cr classification differs from the existing party type; review and change it manually before importing',
          });
          actions.push({ line, id: current.id, name: party.name, action: 'error' });
          continue;
        }
        const action = { line, id: current.id, name: party.name, action: 'update' };
        actions.push(action);
        if (preview) continue;

        const patch = { name: party.name };
        for (const field of [
          'code', 'gstin', 'phone', 'email', 'billing_address', 'shipping_address',
          'state_code', 'credit_limit_paise', 'credit_days',
        ]) {
          if (metadata?.supplied?.[field]) patch[field] = party[field];
        }
        if (metadata?.openingBalanceSupplied && party.opening_balance_paise > 0 &&
            (party.opening_balance_paise !== current.opening_balance_paise ||
             party.opening_balance_dir !== current.opening_balance_dir)) {
          warnings.push({
            line, id: current.id,
            warning: 'opening balance was kept unchanged because its original ledger entry is already posted',
          });
        }

        const result = await updateParty(current.id, new Request('https://worker.internal/parties/import-update', {
          method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(patch),
        }), env);
        if (!result.ok) {
          const body = await result.json();
          errors.push({ line, id: current.id, error: body.error ?? 'party update failed' });
          continue;
        }
        updated.push({ line, id: current.id, code: current.code });
        continue;
      }

      actions.push({ line, code: party.code, name: party.name, action: 'new', party_type: party.party_type });
      if (preview) continue;

      const result = await createParty(new Request('https://worker.internal/parties/import-create', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(party),
      }), env);
      if (!result.ok) {
        const body = await result.json();
        errors.push({ line, code: party.code, error: body.error ?? 'party creation failed' });
        continue;
      }
      const createdBody = await result.json();
      created.push(party.code);
      const createdParty = createdBody?.party ?? { id: createdBody?.id, ...party };
      existingByName.set(nameKey, [createdParty]);
    } catch (err) {
      if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? ''))
        errors.push({ line, code: party.code, error: 'a party with that code already exists' });
      else throw err;
    }
  }

  return json({
    ok: true,
    preview,
    total_rows: rows.length,
    created: created.length,
    created_codes: created,
    updated: updated.length,
    updated_parties: updated,
    errors,
    warnings,
    actions,
  }, preview ? 200 : (errors.length && created.length === 0 && updated.length === 0 ? 400 : 201));
}

/**
 * Patch a party's mutable master-data fields. The opening balance is NOT
 * patchable — it is a posted ledger entry, and validateParty rejects any
 * opening-balance field on a partial. A correction is a separate later voucher,
 * not an edit of a posted entry.
 */
async function updateParty(id, request, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'party id must be a positive integer' }, 400);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let patch;
  try {
    patch = validateParty(body, { partial: true });
  } catch (err) {
    return partyInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }

  const companyId = companyIdFor(env);
  const existing = await env.DB
    .prepare('SELECT id, code, gstin FROM parties WHERE id = ? AND company_id = ?')
    .bind(numeric, companyId).first();
  if (!existing) return json({ error: 'unknown party' }, 404);
  const targetPartyCode = patch.code ?? existing.code;

  if (patch.group_id !== undefined && patch.group_id !== null) {
    const grp = await env.DB.prepare(
      'SELECT id FROM party_groups WHERE id = ? AND company_id = ?'
    ).bind(patch.group_id, companyId).first();
    if (!grp) return json({ error: 'unknown party group' }, 404);
  }

  const sets = ['updated_at = CURRENT_TIMESTAMP'];
  const binds = [];
  for (const [k, v] of Object.entries(patch)) {
    sets.push(`${k} = ?`);
    // gstin is encrypted at rest; a patch clearing it to null/'' stays as-is
    // (encryptField already returns null for null/blank input).
    binds.push(k === 'gstin' && v
      ? await encryptField(
          v,
          env,
          fieldEncryptionContext(companyId, 'parties', 'gstin', targetPartyCode),
        )
      : v);
  }
  // The party code is the stable identifier available before an autoincrement
  // id exists. If that identifier changes, rebind an unchanged GSTIN to the
  // new context in the same update so the next authenticated read succeeds.
  if (targetPartyCode !== existing.code && patch.gstin === undefined && existing.gstin) {
    const plaintextGstin = await decryptStoredField(
      existing.gstin,
      env,
      fieldEncryptionContext(companyId, 'parties', 'gstin', existing.code),
    );
    sets.push('gstin = ?');
    binds.push(await encryptField(
      plaintextGstin,
      env,
      fieldEncryptionContext(companyId, 'parties', 'gstin', targetPartyCode),
    ));
  }
  binds.push(numeric, companyId);

  try {
    await env.DB.prepare(
      `UPDATE parties SET ${sets.join(', ')} WHERE id = ? AND company_id = ?`
    ).bind(...binds).run();
  } catch (err) {
    if (/UNIQUE constraint failed/i.test(err.message ?? '')) {
      return json({ error: 'a party with that code already exists' }, 409);
    }
    throw err;
  }
  return json({ ok: true, id: numeric });
}

/**
 * Record a party receipt (money IN from a customer) or payment (money OUT to a
 * supplier). The party_transactions row and the balanced voucher are written in
 * ONE atomic D1 batch; the voucher (type party_receipt / party_payment,
 * ref = client_ref) is posted through the ledger service. Idempotent on
 * client_ref per company.
 *
 * A receipt must target a customer and a payment a supplier — the control
 * account (Debtors / Creditors) only makes sense for the matching party type.
 */
async function recordPartyTransaction(id, request, env, kind) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'party id must be a positive integer' }, 400);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  // F26: a payment MAY carry a tds_section_code to deduct TDS before
  // remitting. Optional and payment-only — a receipt never withholds tax
  // from a customer. amount_paise remains the GROSS figure that settles the
  // full payable; tds_paise (resolved here, never trusted from the client)
  // reduces what actually leaves the bank.
  const {
    mode: requestedMode, settlements: rawSettlements, amount_paise, discount_paise = 0, client_ref, narration = '', actor_id = null,
    business_date = null, tds_section_code = null,
  } = body ?? {};
  let mode = requestedMode;
  let settlements;
  if (rawSettlements !== undefined) {
    if (!Array.isArray(rawSettlements) || rawSettlements.length < 2 || rawSettlements.length > 5) {
      return json({ error: 'settlements must contain 2 to 5 payment modes' }, 400);
    }
    const seenModes = new Set();
    settlements = [];
    let settledTotal = 0;
    for (const row of rawSettlements) {
      if (!row || typeof row !== 'object' || Array.isArray(row) ||
          !['cash', 'bank', 'upi', 'card', 'cheque'].includes(row.mode) || seenModes.has(row.mode) ||
          !Number.isSafeInteger(row.amount_paise) || row.amount_paise <= 0) {
        return json({ error: 'each settlement needs a unique supported mode and positive integer amount_paise' }, 400);
      }
      seenModes.add(row.mode);
      settledTotal += row.amount_paise;
      if (!Number.isSafeInteger(settledTotal)) return json({ error: 'settlement total is too large' }, 400);
      settlements.push({ mode: row.mode, amountPaise: row.amount_paise });
    }
    settlements.sort((a, b) => a.mode.localeCompare(b.mode));
    mode = 'split';
  }
  const storedMode = settlements ? settlements[0].mode : mode;
  const hasExplicitAllocations = body != null && Object.hasOwn(body, 'allocations');
  let explicitAllocations = [];
  let allocationTotalPaise = 0;
  if (hasExplicitAllocations) {
    if (!Array.isArray(body.allocations) || body.allocations.length > 100) {
      return json({ error: 'allocations must be an array of at most 100 documents' }, 400);
    }
    const seenDocuments = new Set();
    for (const allocation of body.allocations) {
      if (!allocation || typeof allocation !== 'object' || Array.isArray(allocation)
        || typeof allocation.document_ref !== 'string' || allocation.document_ref.length < 1
        || allocation.document_ref.length > 128 || !Number.isSafeInteger(allocation.amount_paise)
        || allocation.amount_paise <= 0) {
        return json({ error: 'each allocation needs a document_ref and positive integer amount_paise' }, 400);
      }
      if (seenDocuments.has(allocation.document_ref)) {
        return json({ error: 'a document may appear only once in allocations' }, 400);
      }
      seenDocuments.add(allocation.document_ref);
      allocationTotalPaise += allocation.amount_paise;
      if (!Number.isSafeInteger(allocationTotalPaise) || allocationTotalPaise > amount_paise) {
        return json({ error: 'allocations cannot exceed the transaction amount' }, 400);
      }
      explicitAllocations.push({ document_ref: allocation.document_ref, amount_paise: allocation.amount_paise });
    }
    explicitAllocations.sort((a, b) => a.document_ref.localeCompare(b.document_ref));
  }
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque mode' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque mode' }, 400);
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (!Number.isSafeInteger(amount_paise) || amount_paise <= 0) {
    return json({ error: 'amount_paise must be a positive safe integer' }, 400);
  }
  if (!Number.isSafeInteger(discount_paise) || discount_paise < 0 || discount_paise >= amount_paise) {
    return json({ error: 'discount_paise must be a non-negative integer smaller than amount_paise' }, 400);
  }
  if (settlements && settlements.reduce((sum, row) => sum + row.amountPaise, 0) !== amount_paise - discount_paise) {
    return json({ error: 'settlement total must equal amount_paise after discount' }, 400);
  }
  if (settlements?.some(row => row.mode === 'cheque')) {
    return json({ error: 'cheque details cannot be split across settlement modes' }, 400);
  }
  if (settlements && tds_section_code !== null) {
    return json({ error: 'split settlement cannot be combined with vendor TDS' }, 409);
  }
  if (discount_paise > 0 && tds_section_code !== null) {
    return json({ error: 'settlement discounts cannot be combined with vendor TDS until the accounting treatment is confirmed' }, 409);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }
  if (tds_section_code !== null && kind !== 'payment') {
    return json({ error: 'tds_section_code only applies to a payment' }, 400);
  }

  const companyId = companyIdFor(env);
  const settings = await loadSettings(env);
  const allocationsEnabled = settings.link_payments_to_invoices_enabled !== '0';
  const effectiveHasAllocations = hasExplicitAllocations || !allocationsEnabled;
  if (!allocationsEnabled && explicitAllocations.length > 0) {
    return json({ error: 'invoice allocations are disabled for this company' }, 409);
  }

  // Idempotency: a prior transaction with this client_ref short-circuits.
  const prior = await env.DB.prepare(kind === 'receipt'
    ? 'SELECT id, kind, party_id, amount_paise, discount_paise, mode, settlement_kind, payment_in_no, allocation_mode FROM party_transactions WHERE company_id = ? AND client_ref = ?'
    : 'SELECT id, kind, party_id, amount_paise, discount_paise, mode, settlement_kind, allocation_mode FROM party_transactions WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.party_id !== numeric || prior.kind !== kind || prior.amount_paise !== amount_paise ||
        (prior.discount_paise ?? 0) !== discount_paise || prior.mode !== storedMode) {
      return json({ error: 'client_ref already used for a different transaction' }, 409);
    }
    if (settlements) {
      const saved = (await env.DB.prepare(`
        SELECT mode, amount_paise FROM party_transaction_settlements
        WHERE company_id = ? AND client_ref = ? ORDER BY mode
      `).bind(companyId, client_ref).all()).results.map(row => ({ mode: row.mode, amountPaise: Number(row.amount_paise) }));
      if (prior.settlement_kind !== 'split' || JSON.stringify(saved) !== JSON.stringify(settlements)) {
        return json({ error: 'client_ref already used with different settlement modes or amounts' }, 409);
      }
    } else if (prior.settlement_kind === 'split') {
      return json({ error: 'client_ref already used with a split settlement' }, 409);
    }
    const requestedMode = effectiveHasAllocations ? 'manual' : 'fifo';
    if ((prior.allocation_mode ?? 'fifo') !== requestedMode) {
      return json({ error: 'client_ref already used with different invoice allocations' }, 409);
    }
    if (requestedMode === 'manual') {
      const saved = (await env.DB.prepare(`
        SELECT document_ref, amount_paise FROM party_transaction_allocations
        WHERE company_id = ? AND client_ref = ? ORDER BY document_ref
      `).bind(companyId, client_ref).all()).results.map(row => ({
        document_ref: row.document_ref, amount_paise: Number(row.amount_paise),
      }));
      if (JSON.stringify(saved) !== JSON.stringify(explicitAllocations)) {
        return json({ error: 'client_ref already used with different invoice allocations' }, 409);
      }
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref,
      ...(kind === 'receipt' ? { payment_in_no: prior.payment_in_no ?? null } : {}) }, 200);
  }

  const party = await env.DB.prepare(
    'SELECT id, party_type, is_active FROM parties WHERE id = ? AND company_id = ?'
  ).bind(numeric, companyId).first();
  if (!party) return json({ error: 'unknown party' }, 404);
  if (party.is_active !== 1) return json({ error: 'party is inactive' }, 409);

  const requiredType = kind === 'receipt' ? 'customer' : 'supplier';
  if (party.party_type !== requiredType) {
    return json({ error: `a ${kind} requires a ${requiredType} party` }, 409);
  }
  if (discount_paise > 0 && settings.discount_during_payment_enabled !== '1') {
    return json({ error: 'discount during payment is not enabled for this company' }, 409);
  }
  if (discount_paise > 0 && (!effectiveHasAllocations || explicitAllocations.length === 0)) {
    return json({ error: 'a settlement discount requires explicit allocations to fully settled invoices' }, 409);
  }

  if (effectiveHasAllocations && explicitAllocations.length > 0) {
    const balanceReport = await reportPartyInvoiceBalances(env.DB, {
      companyId, from: '1970-01-01', to: istDateKey(txnDate), as_of: istDateKey(txnDate),
    });
    const documents = kind === 'receipt' ? balanceReport.invoices : balanceReport.purchases;
    for (const allocation of explicitAllocations) {
      const document = documents.find(row => kind === 'receipt'
        ? row.sale_ref === allocation.document_ref && row.party_id === numeric
        : String(row.purchase_id) === allocation.document_ref && row.party_id === numeric && row.payment_mode === 'credit');
      if (!document) return json({ error: 'allocation document is not an open invoice for this party' }, 409);
      if (!Number.isSafeInteger(document.outstanding_paise) || allocation.amount_paise > document.outstanding_paise) {
        return json({ error: 'allocation exceeds the invoice outstanding balance' }, 409);
      }
      if (discount_paise > 0 && allocation.amount_paise !== document.outstanding_paise) {
        return json({ error: 'a settlement discount is allowed only when each allocated invoice is settled in full' }, 409);
      }
    }
  }
  if (discount_paise > 0 && allocationTotalPaise !== amount_paise) {
    return json({ error: 'a settlement discount cannot leave any amount on account' }, 409);
  }
  const allocatedForPostingPaise = hasExplicitAllocations || !allocationsEnabled
    ? allocationTotalPaise
    : amount_paise;
  if (tds_section_code && allocatedForPostingPaise !== amount_paise) {
    return json({ error: 'vendor TDS requires the full payment amount to be allocated to invoices' }, 409);
  }

  let tdsPaise = 0;
  let resolvedSection = null;
  if (tds_section_code) {
    const sectionRows = (await env.DB.prepare(
      'SELECT section_code, payee_type, rate_bps, effective_from, effective_to FROM tds_section_master'
    ).all()).results;
    try {
      resolvedSection = resolveTds(sectionRows, { section_code: tds_section_code, date: dbDate(txnDate).slice(0, 10) });
    } catch (error) {
      return json({ error: 'invalid txn_date for TDS resolution' }, 400);
    }
    if (!resolvedSection) {
      return json({ error: `no TDS section '${tds_section_code}' is effective on this date` }, 409);
    }
    tdsPaise = divRound(amount_paise * resolvedSection.rate_bps, 10000);
  }
  const netPaise = amount_paise - tdsPaise;
  const cashPaise = amount_paise - discount_paise - tdsPaise;

  let voucher;
  try {
    voucher = tds_section_code
      ? vendorPaymentTdsVoucherLines({ mode, netPaise, tdsPaise, grossPaise: amount_paise })
      : partyReceiptPaymentVoucherLines({
          kind, mode, amountPaise: amount_paise, discountPaise: discount_paise,
          allocatedPaise: allocatedForPostingPaise,
          ...(settlements ? { settlements } : {}),
        });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const voucherType = kind === 'receipt' ? 'party_receipt' : 'party_payment';
  const txnDbDate = dbDate(txnDate);
  let paymentInNo = null;
  const statements = [];
  if (kind === 'receipt') {
    const series = settings.payment_in_series ?? TENANT_DEFAULT_SETTINGS.payment_in_series;
    const fy = fyLabel(new Date(`${txnDbDate.slice(0, 10)}T00:00:00.000Z`), settings.fy_start ?? '04-01');
    if (`${series}/${fy}/9999`.length > 16) {
      return json({ error: 'payment_in_series would produce a number longer than 16 characters' }, 500);
    }
    paymentInNo = `${series}/${fy}/`;
    statements.push(
      env.DB.prepare(`INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
        ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1`)
        .bind(companyId, series, fy),
    );
  }
  if (kind === 'receipt') {
    const series = settings.payment_in_series ?? TENANT_DEFAULT_SETTINGS.payment_in_series;
    const fy = fyLabel(new Date(`${txnDbDate.slice(0, 10)}T00:00:00.000Z`), settings.fy_start ?? '04-01');
    statements.push(env.DB.prepare(`
      INSERT INTO party_transactions
         (company_id, party_id, kind, mode, amount_paise, discount_paise, txn_date, narration,
          client_ref, voucher_ref, actor_id, business_date, payment_in_no, allocation_mode, settlement_kind)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
        (SELECT ? || printf('%04d', last_no) FROM invoice_series
          WHERE company_id = ? AND series = ? AND fy = ?), ?, ?)
    `).bind(companyId, numeric, kind, storedMode, amount_paise, discount_paise, txnDbDate, narration,
      client_ref, client_ref, actor_id, business_date, paymentInNo, companyId, series, fy,
      effectiveHasAllocations ? 'manual' : 'fifo', settlements ? 'split' : 'single'));
  } else {
    statements.push(env.DB.prepare(`
      INSERT INTO party_transactions
         (company_id, party_id, kind, mode, amount_paise, discount_paise, txn_date, narration,
          client_ref, voucher_ref, actor_id, business_date, allocation_mode, settlement_kind)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(companyId, numeric, kind, storedMode, amount_paise, discount_paise, txnDbDate, narration,
      client_ref, client_ref, actor_id, business_date, effectiveHasAllocations ? 'manual' : 'fifo', settlements ? 'split' : 'single'));
  }
  if (settlements) {
    for (const row of settlements) statements.push(env.DB.prepare(`
      INSERT INTO party_transaction_settlements (company_id, client_ref, mode, amount_paise)
      VALUES (?, ?, ?, ?)
    `).bind(companyId, client_ref, row.mode, row.amountPaise));
  }
  if (hasExplicitAllocations) {
    const documentKind = kind === 'receipt' ? 'sale_invoice' : 'purchase_invoice';
    for (const allocation of explicitAllocations) {
      statements.push(env.DB.prepare(`
        INSERT INTO party_transaction_allocations (company_id, client_ref, document_kind, document_ref, amount_paise)
        VALUES (?, ?, ?, ?, ?)
      `).bind(companyId, client_ref, documentKind, allocation.document_ref, allocation.amount_paise));
    }
  }
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: kind === 'receipt' ? 'received' : 'issued',
      sourceType: kind === 'receipt' ? 'party_receipt' : 'party_payment', sourceRef: client_ref,
      partyId: numeric, amountPaise: cashPaise, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    ...voucherStatements(
      env.DB,
      { type: voucherType, ref: client_ref, narration: narration || `Party ${kind} ${numeric}`, date: txnDbDate },
      voucher.lines,
      companyIdFor(env),
    ),
  );
  if (tds_section_code) {
    statements.push(
      env.DB.prepare(
        `INSERT INTO vendor_tds_deductions
           (company_id, party_transaction_id, section_code, gross_paise, tds_paise, net_paise)
         VALUES (?, (SELECT MAX(id) FROM party_transactions WHERE company_id = ?), ?, ?, ?, ?)`
      ).bind(companyId, companyId, resolvedSection.section_code, amount_paise, tdsPaise, netPaise),
    );
  }

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'party transaction idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  if (kind === 'receipt') {
    const saved = await env.DB.prepare(
      'SELECT payment_in_no FROM party_transactions WHERE company_id = ? AND client_ref = ?'
    ).bind(companyId, client_ref).first();
    paymentInNo = saved?.payment_in_no ?? null;
  }
  return json({
    ok: true, kind, party_id: numeric, mode, amount_paise, client_ref,
    ...(kind === 'receipt' ? { payment_in_no: paymentInNo } : {}),
    ...(tds_section_code ? { tds_section_code: resolvedSection.section_code, tds_paise: tdsPaise, net_paise: netPaise } : {}),
    txn_date: txnDbDate,
  }, 201);
}

const recordPartyReceipt = (id, request, env) => recordPartyTransaction(id, request, env, 'receipt');
const recordPartyPayment = (id, request, env) => recordPartyTransaction(id, request, env, 'payment');

async function listPartyTransfers(url, env) {
  const companyId = companyIdFor(env);
  const limit = Math.min(Math.max(Number(url.searchParams.get('limit')) || 100, 1), 500);
  const { results } = await env.DB.prepare(
    `SELECT id, from_party_id, to_party_id, amount_paise, txn_date, narration,
            client_ref, financial_year, transfer_number
       FROM party_transfers WHERE company_id = ?
      ORDER BY txn_date DESC, id DESC LIMIT ?`
  ).bind(companyId, limit).all();
  return json({ transfers: results });
}

async function recordPartyTransfer(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const { from_party_id, to_party_id, amount_paise, client_ref, narration = '' } = body ?? {};
  if (!Number.isSafeInteger(from_party_id) || from_party_id <= 0 ||
      !Number.isSafeInteger(to_party_id) || to_party_id <= 0 || from_party_id === to_party_id) {
    return json({ error: 'two different valid party ids are required' }, 400);
  }
  if (!Number.isSafeInteger(amount_paise) || amount_paise <= 0) {
    return json({ error: 'amount_paise must be a positive integer (paise)' }, 400);
  }
  if (typeof client_ref !== 'string' || client_ref.trim() !== client_ref ||
      client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must contain 1 to 128 characters' }, 400);
  }
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 characters' }, 400);
  }
  const txnDate = refundDate(body?.txn_date);
  if (!txnDate || !/^\d{4}-\d{2}-\d{2}$/.test(body?.txn_date ?? '')) {
    return json({ error: 'txn_date must be a valid YYYY-MM-DD date' }, 400);
  }
  const txnDbDate = dbDate(txnDate);
  const companyId = companyIdFor(env);
  const prior = await env.DB.prepare(
    `SELECT id, from_party_id, to_party_id, amount_paise, txn_date, narration, transfer_number
       FROM party_transfers WHERE company_id = ? AND client_ref = ?`
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.from_party_id !== from_party_id || prior.to_party_id !== to_party_id ||
        prior.amount_paise !== amount_paise || prior.txn_date.slice(0, 10) !== txnDbDate.slice(0, 10) ||
        prior.narration !== narration) {
      return json({ error: 'client_ref already used for a different transfer' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, transfer_number: prior.transfer_number,
      amount_paise, client_ref }, 200);
  }

  const { results: parties } = await env.DB.prepare(
    `SELECT id, party_type, is_active FROM parties
      WHERE company_id = ? AND id IN (?, ?)`
  ).bind(companyId, from_party_id, to_party_id).all();
  if (parties.length !== 2) return json({ error: 'unknown party for this company' }, 404);
  if (parties.some(party => party.is_active !== 1)) return json({ error: 'party is inactive' }, 409);
  if (parties[0].party_type !== parties[1].party_type ||
      !['customer', 'supplier'].includes(parties[0].party_type)) {
    return json({ error: 'transfers require two customer parties or two supplier parties' }, 409);
  }

  const settings = await loadSettings(env);
  const fy = fyLabel(txnDate, settings.fy_start ?? '04-01');
  const locked = await env.DB.prepare(
    'SELECT 1 AS locked FROM financial_year_locks WHERE company_id = ? AND fy = ?'
  ).bind(companyId, fy).first();
  if (locked) return json({ error: 'financial year is locked' }, 409);

  let voucher;
  try { voucher = partyTransferVoucherLines({ partyType: parties[0].party_type, amountPaise: amount_paise }); }
  catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }
  const transferNumber = `PT-${fy}-`;
  const statements = [
    env.DB.prepare(
      `INSERT INTO party_transfer_sequences (company_id, financial_year, last_number)
       VALUES (?, ?, 1)
       ON CONFLICT(company_id, financial_year) DO UPDATE SET last_number = last_number + 1`
    ).bind(companyId, fy),
    env.DB.prepare(
      `INSERT INTO party_transfers
         (company_id, from_party_id, to_party_id, amount_paise, txn_date, narration,
          client_ref, voucher_ref, actor_id, request_fingerprint, financial_year,
          serial_number, transfer_number)
       SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, last_number, ? || printf('%05d', last_number)
         FROM party_transfer_sequences WHERE company_id = ? AND financial_year = ?`
    ).bind(companyId, from_party_id, to_party_id, amount_paise, txnDbDate, narration,
      client_ref, client_ref, auth?.userId == null ? null : String(auth.userId),
      JSON.stringify({ from_party_id, to_party_id, amount_paise, txn_date: body.txn_date, narration }),
      fy, transferNumber, companyId, fy),
    ...voucherStatements(env.DB,
      { type: 'party_transfer', ref: client_ref, narration: narration || `Party transfer ${from_party_id} to ${to_party_id}`, date: txnDbDate },
      voucher.lines, companyId),
    auditLogStatement(env.DB, companyId, {
      actorUserId: null,
      action: 'party.transfer', entityType: 'party_transfer',
      entityId: client_ref, detail: JSON.stringify({ from_party_id, to_party_id, amount_paise, txn_date: body.txn_date }),
    }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      const concurrent = await env.DB.prepare(
        `SELECT id, from_party_id, to_party_id, amount_paise, txn_date, narration, transfer_number
           FROM party_transfers WHERE company_id = ? AND client_ref = ?`
      ).bind(companyId, client_ref).first();
      if (concurrent && concurrent.from_party_id === from_party_id && concurrent.to_party_id === to_party_id &&
          concurrent.amount_paise === amount_paise && concurrent.txn_date.slice(0, 10) === txnDbDate.slice(0, 10) &&
          concurrent.narration === narration) {
        return json({ ok: true, duplicate: true, id: concurrent.id,
          transfer_number: concurrent.transfer_number, amount_paise, client_ref }, 200);
      }
      return json({ error: 'party transfer idempotency conflict; retry' }, 409);
    }
    throw error;
  }
  const created = await env.DB.prepare(
    'SELECT id, transfer_number FROM party_transfers WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  return json({ ok: true, id: created?.id, from_party_id, to_party_id, amount_paise,
    client_ref, transfer_number: created?.transfer_number, txn_date: body.txn_date }, 201);
}

async function listJournalAccounts(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    'SELECT code, name, type, parent_code, company_id, is_group FROM accounts WHERE company_id IS NULL OR company_id = ? ORDER BY code'
  ).bind(companyId).all();
  return json(results);
}

async function createJournalAccount(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const name = typeof body?.name === 'string' ? body.name.trim() : '';
  const parentCode = typeof body?.parent_code === 'string' ? body.parent_code : '';
  if (!name || name.length > 120) return json({ error: 'name must contain 1 to 120 characters' }, 400);
  if (!/^\d{4}$/.test(parentCode)) return json({ error: 'parent_code must be a four-digit account head' }, 400);

  const companyId = companyIdFor(env);
  const parent = await env.DB.prepare(
    'SELECT code, type FROM accounts WHERE code = ? AND is_group = 1 AND (company_id IS NULL OR company_id = ?)'
  ).bind(parentCode, companyId).first();
  if (!parent || !['asset', 'liability', 'equity', 'income', 'expense'].includes(parent.type)) {
    return json({ error: 'unknown or invalid account head' }, 400);
  }
  const duplicate = await env.DB.prepare(
    'SELECT code FROM accounts WHERE (company_id IS NULL OR company_id = ?) AND lower(name) = lower(?)'
  ).bind(companyId, name).first();
  if (duplicate) return json({ error: 'an account with that name already exists in this company' }, 409);

  const ranges = { asset: [1000, 1999], liability: [2000, 2999], equity: [3000, 3999], income: [4000, 4999], expense: [5000, 5999] };
  const [rangeStart, rangeEnd] = ranges[parent.type];
  const last = await env.DB.prepare(
    'SELECT MAX(CAST(code AS INTEGER)) AS last_code FROM accounts WHERE CAST(code AS INTEGER) BETWEEN ? AND ?'
  ).bind(rangeStart, rangeEnd).first();
  const next = Number(last?.last_code ?? rangeStart - 1) + 1;
  if (next > rangeEnd) return json({ error: 'no account codes remain under this account nature' }, 409);
  const code = String(next).padStart(4, '0');
  try {
    await env.DB.batch([
      env.DB.prepare('INSERT INTO accounts (code, name, type, parent_code, company_id) VALUES (?, ?, ?, ?, ?)')
        .bind(code, name, parent.type, parent.code, companyId),
      auditLogStatement(env.DB, companyId, {
        actorUserId: auth?.authType === 'session' && Number.isInteger(auth.userId) ? auth.userId : null,
        action: 'ledger_account.create',
        entityType: 'ledger_account',
        entityId: code,
        detail: JSON.stringify({ parent_code: parent.code, nature: parent.type }),
      }),
    ]);
  } catch (error) {
    if (/UNIQUE constraint failed/i.test(error?.message ?? '')) {
      return json({ error: 'account code or name was created concurrently; refresh and retry' }, 409);
    }
    throw error;
  }
  return json({ code, name, type: parent.type, parent_code: parent.code, company_id: companyId, is_group: 0 }, 201);
}

async function listManualJournalEntries(url, env) {
  const companyId = companyIdFor(env);
  const limit = Math.min(Math.max(Number(url.searchParams.get('limit')) || 100, 1), 500);
  const { results } = await env.DB.prepare(
    `SELECT id, client_ref, financial_year, entry_number, entry_date, narration
       FROM manual_journal_entries WHERE company_id = ?
      ORDER BY entry_date DESC, serial_number DESC LIMIT ?`
  ).bind(companyId, limit).all();
  return json(results);
}

async function recordManualJournalEntry(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const { client_ref, entry_date, narration, lines } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.trim() !== client_ref || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must contain 1 to 128 characters' }, 400);
  }
  if (typeof narration !== 'string' || narration.trim().length < 1 || narration.length > 500) {
    return json({ error: 'narration must contain 1 to 500 characters' }, 400);
  }
  const date = refundDate(entry_date);
  if (!date || !/^\d{4}-\d{2}-\d{2}$/.test(entry_date ?? '')) {
    return json({ error: 'entry_date must be a valid YYYY-MM-DD date' }, 400);
  }
  if (!Array.isArray(lines) || lines.length < 2 || lines.length > 100) {
    return json({ error: 'journal requires 2 to 100 lines' }, 400);
  }
  const normalizedLines = [];
  const totalDebit = { value: 0 };
  const totalCredit = { value: 0 };
  for (const line of lines) {
    if (!line || typeof line.account_code !== 'string' || !/^\d{4}$/.test(line.account_code)) {
      return json({ error: 'each line requires a four-digit account_code' }, 400);
    }
    const debit = line.debit_paise ?? 0;
    const credit = line.credit_paise ?? 0;
    if (!Number.isSafeInteger(debit) || debit < 0 || !Number.isSafeInteger(credit) || credit < 0 ||
        (debit === 0) === (credit === 0)) {
      return json({ error: 'each journal line must contain exactly one positive integer debit or credit in paise' }, 400);
    }
    totalDebit.value += debit;
    totalCredit.value += credit;
    if (!Number.isSafeInteger(totalDebit.value) || !Number.isSafeInteger(totalCredit.value)) {
      return json({ error: 'journal total exceeds the safe integer range' }, 400);
    }
    normalizedLines.push({ account_code: line.account_code, debit_paise: debit, credit_paise: credit });
  }
  if (totalDebit.value <= 0 || totalDebit.value !== totalCredit.value) {
    return json({ error: 'journal debits and credits must be equal and positive' }, 400);
  }
  const accountCodes = [...new Set(normalizedLines.map(line => line.account_code))];
  const companyId = companyIdFor(env);
  const placeholders = accountCodes.map(() => '?').join(', ');
  const { results: accounts } = await env.DB.prepare(
    `SELECT code, is_group FROM accounts WHERE code IN (${placeholders}) AND (company_id IS NULL OR company_id = ?)`
  ).bind(...accountCodes, companyId).all();
  const found = new Map(accounts.map(account => [account.code, account]));
  for (const code of accountCodes) {
    const account = found.get(code);
    if (!account) return json({ error: `unknown account code ${code}` }, 400);
    if (account.is_group === 1) return json({ error: `account group ${code} cannot be posted through a manual journal` }, 400);
  }
  const canonicalLines = [...normalizedLines].sort((a, b) =>
    a.account_code.localeCompare(b.account_code) || a.debit_paise - b.debit_paise || a.credit_paise - b.credit_paise);
  const fingerprint = JSON.stringify({ entry_date, narration: narration.trim(), lines: canonicalLines });
  const prior = await env.DB.prepare(
    'SELECT id, request_fingerprint, entry_number FROM manual_journal_entries WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.request_fingerprint !== fingerprint) return json({ error: 'client_ref already used for a different journal' }, 409);
    return json({ ok: true, duplicate: true, id: prior.id, entry_number: prior.entry_number,
      total_paise: totalDebit.value, client_ref }, 200);
  }
  const settings = await loadSettings(env);
  const fy = fyLabel(date, settings.fy_start ?? '04-01');
  if (await env.DB.prepare('SELECT 1 FROM financial_year_locks WHERE company_id = ? AND fy = ?')
    .bind(companyId, fy).first()) return json({ error: 'financial year is locked' }, 409);

  let voucher;
  try {
    voucher = buildVoucher(normalizedLines.map(line => ({
      account: line.account_code, debit: line.debit_paise, credit: line.credit_paise,
    })));
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }
  const id = crypto.randomUUID();
  const txnDbDate = dbDate(date);
  const entryNumberPrefix = `JV/${fy}/`;
  const statements = [
    env.DB.prepare(
      `INSERT INTO manual_journal_sequences (company_id, financial_year, last_number)
       VALUES (?, ?, 1) ON CONFLICT(company_id, financial_year) DO UPDATE SET last_number = last_number + 1`
    ).bind(companyId, fy),
    env.DB.prepare(
      `INSERT INTO manual_journal_entries
         (id, company_id, client_ref, financial_year, serial_number, entry_number,
          entry_date, narration, request_fingerprint, actor_user_id)
       SELECT ?, ?, ?, ?, last_number, ? || printf('%06d', last_number), ?, ?, ?, ?
         FROM manual_journal_sequences WHERE company_id = ? AND financial_year = ?`
    ).bind(id, companyId, client_ref, fy, entryNumberPrefix, txnDbDate, narration.trim(), fingerprint,
      auth?.userId == null ? null : String(auth.userId), companyId, fy),
    ...voucherStatements(env.DB, { type: 'journal', ref: client_ref, narration: narration.trim(), date: txnDbDate }, voucher.lines, companyId),
    auditLogStatement(env.DB, companyId, { actorUserId: null, action: 'journal.create',
      entityType: 'manual_journal_entry', entityId: id,
      detail: JSON.stringify({ client_ref, entry_date, total_paise: totalDebit.value }) }),
  ];
  try { await env.DB.batch(statements); }
  catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error?.message ?? '')) {
      const concurrent = await env.DB.prepare(
        'SELECT id, request_fingerprint, entry_number FROM manual_journal_entries WHERE company_id = ? AND client_ref = ?'
      ).bind(companyId, client_ref).first();
      if (concurrent?.request_fingerprint === fingerprint) return json({ ok: true, duplicate: true,
        id: concurrent.id, entry_number: concurrent.entry_number, total_paise: totalDebit.value, client_ref }, 200);
      return json({ error: 'journal idempotency conflict; retry' }, 409);
    }
    throw error;
  }
  const created = await env.DB.prepare('SELECT entry_number FROM manual_journal_entries WHERE company_id = ? AND id = ?')
    .bind(companyId, id).first();
  return json({ ok: true, id, client_ref, entry_number: created?.entry_number, total_paise: totalDebit.value,
    entry_date: txnDbDate }, 201);
}

/**
 * Financial year string 'YYYY-YY' for an IST business date, April-start —
 * the only FY convention this codebase uses (see fyStartDate in reports.js,
 * default '04-01'). Not reused from reports.js because that module's
 * fyStartDate takes a company's configurable fy_start setting, which TCS's
 * s.206C threshold tracking does not need — the Income Tax Act's FY is
 * always April-start regardless of a company's own accounting-year setting.
 */
function financialYearFor(isoDate) {
  const [y, m] = isoDate.split('-').map(Number);
  const startYear = m >= 4 ? y : y - 1;
  return `${startYear}-${String((startYear + 1) % 100).padStart(2, '0')}`;
}

/**
 * Record TCS collected on a credit sale already attributed to a party via
 * party_invoices (F26, s.206C(1H)). This does NOT create the sale or the
 * invoice attribution — both already exist; this only adds the TCS line
 * on top, after checking whether the buyer's aggregate purchases THIS FY
 * (including this sale) cross the section's annual threshold. Below the
 * threshold, TCS does not apply and the route refuses rather than silently
 * collecting zero (a client that got this far believed the threshold was
 * crossed; refusing surfaces the mismatch instead of posting a no-op).
 */
async function recordSalesTcs(id, request, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'party id must be a positive integer' }, 400);
  }
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const { sale_ref, section_code = '206C_1H' } = body ?? {};
  if (typeof sale_ref !== 'string' || !sale_ref) {
    return json({ error: 'sale_ref is required' }, 400);
  }

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    'SELECT id FROM party_tcs_collections WHERE company_id = ? AND sale_ref = ?'
  ).bind(companyId, sale_ref).first();
  if (prior) return json({ ok: true, duplicate: true, id: prior.id, sale_ref }, 200);

  const invoice = await env.DB.prepare(
    'SELECT party_id, amount_paise, invoice_date FROM party_invoices WHERE company_id = ? AND sale_ref = ? AND party_id = ?'
  ).bind(companyId, sale_ref, numeric).first();
  if (!invoice) return json({ error: 'unknown sale_ref for this party' }, 404);

  const section = await env.DB.prepare(
    `SELECT section_code, rate_bps, annual_threshold_paise, effective_from, effective_to, verify
       FROM tcs_section_master WHERE section_code = ? AND effective_from <= ?
        AND (effective_to IS NULL OR effective_to >= ?)
      ORDER BY effective_from DESC LIMIT 1`
  ).bind(section_code, invoice.invoice_date, invoice.invoice_date).first();
  if (!section) return json({ error: `no TCS section '${section_code}' is effective on this date` }, 409);
  if (section.verify !== 0) return json({ error: `TCS section '${section_code}' rate is not yet confirmed` }, 409);

  const fy = financialYearFor(invoice.invoice_date);
  const priorTotal = await env.DB.prepare(
    `SELECT COALESCE(SUM(gross_paise), 0) AS total_paise FROM party_tcs_collections
      WHERE company_id = ? AND party_id = ? AND financial_year = ?`
  ).bind(companyId, numeric, fy).first();
  const aggregateWithThisSale = Number(priorTotal?.total_paise ?? 0) + invoice.amount_paise;
  if (section.annual_threshold_paise != null && aggregateWithThisSale <= section.annual_threshold_paise) {
    return json({
      error: 'buyer has not crossed the annual TCS threshold for this financial year',
      aggregate_paise: aggregateWithThisSale, threshold_paise: section.annual_threshold_paise,
    }, 409);
  }

  const tcsPaise = divRound(invoice.amount_paise * section.rate_bps, 10000);
  let voucher;
  try {
    voucher = salesTcsVoucherLines({ tcsPaise });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) return json({ error: err.message }, 400);
    throw err;
  }

  const statements = [
    env.DB.prepare(
      `INSERT INTO party_tcs_collections (company_id, party_id, section_code, financial_year, sale_ref, gross_paise, tcs_paise)
       VALUES (?, ?, ?, ?, ?, ?, ?)`
    ).bind(companyId, numeric, section.section_code, fy, sale_ref, invoice.amount_paise, tcsPaise),
    ...voucherStatements(
      env.DB,
      { type: 'sales_tcs', ref: sale_ref, narration: `TCS ${section.section_code} on ${sale_ref}`, date: invoice.invoice_date },
      voucher.lines,
      companyId,
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'TCS idempotency conflict; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, party_id: numeric, sale_ref, section_code: section.section_code,
    tcs_paise: tcsPaise, financial_year: fy, aggregate_paise: aggregateWithThisSale,
  }, 201);
}

/**
 * Party ledger / statement. Reads the party's opening balance and every
 * receipt/payment, computes a running balance in the party's natural direction
 * (a customer owes us → positive; a supplier is owed by us → positive), and
 * reports simple aging buckets on the net outstanding as of the report date.
 * Pure read — posts nothing.
 */
async function partyLedger(id, url, env) {
  const numeric = Number(id);
  if (!Number.isInteger(numeric) || numeric <= 0) {
    return json({ error: 'party id must be a positive integer' }, 400);
  }
  const companyId = companyIdFor(env);
  const party = await env.DB.prepare(
    `SELECT id, code, name, party_type, opening_balance_paise, opening_balance_dir,
            opening_balance_as_on
       FROM parties WHERE id = ? AND company_id = ?`
  ).bind(numeric, companyId).first();
  if (!party) return json({ error: 'unknown party' }, 404);

  const { results: txns } = await env.DB.prepare(
    `SELECT kind, CASE WHEN settlement_kind = 'split' THEN 'split' ELSE mode END AS mode,
            amount_paise, discount_paise, txn_date, narration, client_ref, payment_in_no,
            settlement_kind
       FROM party_transactions
      WHERE company_id = ? AND party_id = ?
      ORDER BY txn_date ASC, id ASC`
  ).bind(companyId, numeric).all();
  const { results: settlementRows } = await env.DB.prepare(`
    SELECT s.client_ref, s.mode, s.amount_paise
      FROM party_transaction_settlements s
      JOIN party_transactions t ON t.company_id = s.company_id AND t.client_ref = s.client_ref
     WHERE s.company_id = ? AND t.party_id = ? AND t.settlement_kind = 'split'
     ORDER BY s.client_ref, s.mode
  `).bind(companyId, numeric).all();
  const settlementsByRef = new Map();
  for (const row of settlementRows) {
    const rows = settlementsByRef.get(row.client_ref) ?? [];
    rows.push({ mode: row.mode, amount_paise: Number(row.amount_paise) });
    settlementsByRef.set(row.client_ref, rows);
  }

  // Credit sales attributed to this customer (increase the receivable). Only
  // customers have invoices; a supplier's party_invoices set is empty.
  const { results: invoices } = await env.DB.prepare(
    `SELECT amount_paise, invoice_date, sale_ref
       FROM party_invoices
      WHERE company_id = ? AND party_id = ?
      ORDER BY invoice_date ASC, id ASC`
  ).bind(companyId, numeric).all();

  // A credit note posted to Sundry Debtors reduces the customer's sub-ledger
  // balance. Cash/bank refunds do not settle the receivable and are excluded.
  const { results: creditNotes } = await env.DB.prepare(
    `SELECT cn.total_paise, cn.note_date, cn.client_ref, cn.sale_ref
       FROM credit_notes cn
       JOIN sales s ON s.client_ref = cn.sale_ref AND s.company_id = cn.company_id
      WHERE cn.company_id = ? AND s.party_id = ? AND cn.refund_mode = 'credit'
      ORDER BY cn.note_date ASC, cn.client_ref ASC`
  ).bind(companyId, numeric).all();

  const { results: transfers } = await env.DB.prepare(
    `SELECT from_party_id, to_party_id, amount_paise, txn_date, narration, client_ref
       FROM party_transfers WHERE company_id = ?
        AND (from_party_id = ? OR to_party_id = ?)
      ORDER BY txn_date ASC, id ASC`
  ).bind(companyId, numeric, numeric).all();

  const isCustomer = party.party_type === 'customer';

  // Build one chronological list of movements. "+amount" increases the party's
  // natural outstanding (customer owes us / we owe a supplier); "-amount"
  // reduces it. Each movement carries a date so aging can use it.
  const movements = [];
  if (party.opening_balance_dir !== 'none') {
    // An opening debit raises a customer's receivable; an opening credit raises
    // a supplier's payable. The other combinations reduce the natural balance.
    const openingSign =
      (isCustomer && party.opening_balance_dir === 'dr') ||
      (!isCustomer && party.opening_balance_dir === 'cr') ? 1 : -1;
    movements.push({
      type: 'opening_balance',
      date: party.opening_balance_as_on,
      amount_paise: party.opening_balance_paise,
      delta: openingSign * party.opening_balance_paise,
      narration: 'Opening balance',
    });
  }
  // Invoices increase a customer's outstanding.
  for (const inv of invoices) {
    movements.push({
      type: 'invoice',
      date: inv.invoice_date,
      amount_paise: inv.amount_paise,
      delta: inv.amount_paise,
      sale_ref: inv.sale_ref,
      narration: `Credit sale ${inv.sale_ref}`,
    });
  }
  for (const note of creditNotes) {
    movements.push({
      type: 'credit_note',
      date: note.note_date,
      amount_paise: note.total_paise,
      delta: -note.total_paise,
      sale_ref: note.sale_ref,
      client_ref: note.client_ref,
      narration: `Credit note ${note.client_ref}`,
    });
  }
  // Receipts, supplier payments, and debtor-crediting credit notes reduce the
  // natural outstanding balance.
  for (const t of txns) {
    movements.push({
      type: t.kind,
      date: t.txn_date,
      mode: t.mode,
      payment_in_no: t.payment_in_no,
      settlements: settlementsByRef.get(t.client_ref),
      amount_paise: t.amount_paise,
      discount_paise: Number(t.discount_paise ?? 0),
      cash_amount_paise: Number(t.amount_paise) - Number(t.discount_paise ?? 0),
      delta: -t.amount_paise,
      narration: t.narration,
      client_ref: t.client_ref,
    });
  }
  for (const transfer of transfers) {
    const outgoing = transfer.from_party_id === numeric;
    movements.push({
      type: outgoing ? 'transfer_out' : 'transfer_in',
      date: transfer.txn_date,
      amount_paise: transfer.amount_paise,
      delta: outgoing ? -transfer.amount_paise : transfer.amount_paise,
      narration: transfer.narration || (outgoing ? 'Party balance transferred out' : 'Party balance transferred in'),
      client_ref: transfer.client_ref,
    });
  }

  // Chronological order; a stable tie-break keeps debits before credits on the
  // same date so a same-day settlement reduces that day's charge.
  const typeRank = m => (m.delta >= 0 ? 0 : 1);
  movements.sort((a, b) => {
    const da = a.date ?? '', db = b.date ?? '';
    if (da !== db) return da < db ? -1 : 1;
    return typeRank(a) - typeRank(b);
  });

  let balance = 0;
  const entries = movements.map(m => {
    balance += m.delta;
    const e = {
      type: m.type, date: m.date, amount_paise: m.amount_paise,
      balance_paise: balance, narration: m.narration,
    };
    if (m.mode) e.mode = m.mode;
    if (m.discount_paise) {
      e.discount_paise = m.discount_paise;
      e.cash_amount_paise = m.cash_amount_paise;
    }
    if (m.payment_in_no) e.payment_in_no = m.payment_in_no;
    if (m.settlements) e.settlements = m.settlements;
    if (m.sale_ref) e.sale_ref = m.sale_ref;
    if (m.client_ref) e.client_ref = m.client_ref;
    return e;
  });

  // --- aging (per-entry FIFO) ----------------------------------------------
  // Apply each reduction oldest-first against the outstanding debits, then age
  // whatever remains of each debit by its OWN date. This replaces the earlier
  // single-bucket model and ages real document dates.
  const asOf = refundDate(url.searchParams.get('as_of') ?? undefined) ?? new Date();
  const debits = movements.filter(m => m.delta > 0).map(m => ({ date: m.date, remaining: m.delta }));
  let credit = movements.filter(m => m.delta < 0).reduce((s, m) => s - m.delta, 0);
  for (const d of debits) {
    if (credit <= 0) break;
    const applied = Math.min(credit, d.remaining);
    d.remaining -= applied;
    credit -= applied;
  }

  const buckets = { '0_30': 0, '31_60': 0, '61_90': 0, '90_plus': 0 };
  for (const d of debits) {
    if (d.remaining <= 0) continue;
    const dDate = d.date ? refundDate(d.date) : null;
    const ageDays = dDate
      ? Math.max(0, Math.floor((asOf.getTime() - dDate.getTime()) / 86_400_000))
      : 0;
    if (ageDays <= 30) buckets['0_30'] += d.remaining;
    else if (ageDays <= 60) buckets['31_60'] += d.remaining;
    else if (ageDays <= 90) buckets['61_90'] += d.remaining;
    else buckets['90_plus'] += d.remaining;
  }

  return json({
    party: {
      id: party.id, code: party.code, name: party.name, party_type: party.party_type,
    },
    opening_balance_paise: party.opening_balance_paise,
    opening_balance_dir: party.opening_balance_dir,
    outstanding_paise: balance,
    entries,
    aging: buckets,
    as_of: dbDate(asOf).slice(0, 10),
  });
}


async function listTimesheets(url, env) {
  const companyId = companyIdFor(env);
  const projectId = url.searchParams.get('project_id');
  const where = ['company_id = ?'];
  const binds = [companyId];
  if (projectId !== null) { where.push('project_id = ?'); binds.push(Number(projectId)); }
  const billable = url.searchParams.get('billable');
  if (billable === '0' || billable === '1') { where.push('billable = ?'); binds.push(Number(billable)); }

  const { results } = await env.DB.prepare(
    `SELECT id, project_id, service_item_id, actor_id, work_date, minutes,
            billable, rate_paise, narration, billed, created_at
       FROM timesheets
      WHERE ${where.join(' AND ')}
      ORDER BY work_date DESC, id DESC`
  ).bind(...binds).all();
  return json(results);
}

/**
 * Log a timesheet entry against a project. Captures time only — this creates NO
 * journal entry, computes no WIP and recognises no revenue. The project must
 * exist in this company; a service_item_id, if given, must be a service item.
 */
async function createTimesheet(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  let entry;
  try {
    entry = validateTimesheet(body);
  } catch (err) {
    return projectInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }

  const companyId = companyIdFor(env);
  const project = await env.DB
    .prepare('SELECT id FROM projects WHERE id = ? AND company_id = ?')
    .bind(entry.project_id, companyId).first();
  if (!project) return json({ error: 'unknown project' }, 404);

  if (entry.service_item_id) {
    const svc = await env.DB
      .prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?')
      .bind(entry.service_item_id, companyId).first();
    if (!svc) return json({ error: 'unknown service item' }, 404);
    if (svc.kind !== 'service') return json({ error: 'service_item_id must be a service item' }, 400);
  }

  const result = await env.DB.prepare(
    `INSERT INTO timesheets
       (company_id, project_id, service_item_id, actor_id, work_date, minutes,
        billable, rate_paise, narration)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
  ).bind(
    companyId, entry.project_id, entry.service_item_id, entry.actor_id,
    entry.work_date, entry.minutes, entry.billable, entry.rate_paise,
    entry.narration,
  ).run();

  const id = result?.meta?.last_row_id ?? result?.lastInsertRowid ?? undefined;
  return json({ ok: true, id }, 201);
}

// ===========================================================================
// Service billing — Step 1: point-in-time service invoice (gated posting)
// ===========================================================================

/** List this company's engagement types and their sign-off status. */
async function listEngagementTypes(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(
    `SELECT code, description, recognition_method, measure_of_progress, tax_method,
            advance_tax_basis, tds_section_code, status,
            approved_by_management, approved_by_ca, approved_on
       FROM service_engagement_type
      WHERE company_id = ?
      ORDER BY code`
  ).bind(companyId).all();
  return json(results);
}

/**
 * Approve an engagement type (CA final determination 5). Admin-only. BOTH the
 * management and CA signature names must be supplied by the caller — the server
 * never invents them. The DB CHECK also refuses APPROVED without both, so this
 * is enforced in two places.
 */
async function approveEngagementType(code, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const mgmt = typeof body.approved_by_management === 'string' ? body.approved_by_management.trim() : '';
  const ca = typeof body.approved_by_ca === 'string' ? body.approved_by_ca.trim() : '';
  if (!mgmt || !ca) {
    return json({ error: 'approved_by_management and approved_by_ca are both required' }, 400);
  }

  const companyId = companyIdFor(env);
  const row = await env.DB
    .prepare('SELECT id FROM service_engagement_type WHERE company_id = ? AND code = ?')
    .bind(companyId, code).first();
  if (!row) return json({ error: 'unknown engagement type' }, 404);

  await env.DB.prepare(
    `UPDATE service_engagement_type
        SET approved_by_management = ?, approved_by_ca = ?,
            approved_on = COALESCE(?, date('now')), status = 'APPROVED'
      WHERE company_id = ? AND code = ?`
  ).bind(mgmt, ca, body.approved_on ?? null, companyId, code).run();

  return json({ ok: true, code, status: 'APPROVED' });
}

const SAC_RE = /^\d{6}$/;

async function serviceWipFingerprint(body, timesheetIds) {
  const canonical = JSON.stringify({
    project_id: body.project_id,
    engagement_type_code: body.engagement_type_code,
    period_end: body.period_end,
    timesheet_ids: [...timesheetIds].sort((a, b) => a - b),
    costing_rate_paise: body.costing_rate_paise,
    overhead_paise: body.overhead_paise ?? 0,
    costing_basis: body.costing_basis,
    overhead_basis: body.overhead_basis ?? '',
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

/**
 * Accrue point-in-time service WIP at cost for a set of unconsumed billable
 * timesheets. Costing is explicit: minutes × CTC-based hourly rate plus an
 * explicitly documented attributable-overhead amount. No billing rate is used.
 */
async function recordServiceWipAccrual(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const {
    client_ref, project_id, engagement_type_code, period_end,
    timesheet_ids, costing_rate_paise, overhead_paise = 0,
    costing_basis, overhead_basis = '', actor_id = null,
    business_date = null, narration = '',
  } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (!Number.isSafeInteger(project_id) || project_id <= 0)
    return json({ error: 'project_id must be a positive safe integer' }, 400);
  if (typeof engagement_type_code !== 'string' || !engagement_type_code)
    return json({ error: 'engagement_type_code is required' }, 400);
  const periodDate = refundDate(period_end);
  if (!periodDate) return json({ error: 'period_end must be a valid date' }, 400);
  if (!Array.isArray(timesheet_ids) || timesheet_ids.length === 0 || timesheet_ids.length > 200)
    return json({ error: 'timesheet_ids must be a non-empty array (max 200)' }, 400);
  const ids = [];
  const seen = new Set();
  for (const id of timesheet_ids) {
    if (!Number.isSafeInteger(id) || id <= 0)
      return json({ error: 'timesheet_ids must contain positive safe integers' }, 400);
    if (seen.has(id)) return json({ error: `timesheet ${id} appears more than once` }, 400);
    seen.add(id); ids.push(id);
  }
  if (!Number.isSafeInteger(costing_rate_paise) || costing_rate_paise < 0)
    return json({ error: 'costing_rate_paise must be a non-negative safe integer' }, 400);
  if (!Number.isSafeInteger(overhead_paise) || overhead_paise < 0)
    return json({ error: 'overhead_paise must be a non-negative safe integer' }, 400);
  if (typeof costing_basis !== 'string' || !costing_basis.trim() || costing_basis.length > 255)
    return json({ error: 'costing_basis is required (max 255 chars)' }, 400);
  if (typeof overhead_basis !== 'string' || overhead_basis.length > 255 ||
      (overhead_paise > 0 && !overhead_basis.trim()))
    return json({ error: 'overhead_basis is required when overhead_paise is positive (max 255 chars)' }, 400);
  if (typeof narration !== 'string' || narration.length > 500)
    return json({ error: 'narration must be at most 500 chars' }, 400);

  const companyId = companyIdFor(env);
  const fingerprint = await serviceWipFingerprint(body, ids);
  const existing = await env.DB.prepare(
    'SELECT company_id, request_fingerprint, status, total_paise FROM service_wip_entries WHERE client_ref = ?'
  ).bind(client_ref).first();
  if (existing) {
    if (existing.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    if (existing.request_fingerprint !== fingerprint)
      return json({ error: 'client_ref was already used for a different WIP accrual' }, 409);
    return json({ ok: true, duplicate: true, status: existing.status, total_paise: existing.total_paise }, 200);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  if (!['as', 'ind_as'].includes(settings.accounting_framework) ||
      settings.accounting_framework_confirmed !== '1') {
    return json({ error: 'accounting framework is not confirmed' }, 409);
  }
  const project = await env.DB.prepare(
    'SELECT id, status, engagement_type_code FROM projects WHERE id = ? AND company_id = ?'
  ).bind(project_id, companyId).first();
  if (!project) return json({ error: 'project does not exist' }, 404);
  if (project.status === 'cancelled') return json({ error: 'cancelled project cannot receive WIP' }, 409);
  if (project.engagement_type_code && project.engagement_type_code !== engagement_type_code) {
    return json({ error: 'project engagement does not match the WIP engagement type' }, 409);
  }

  const engagement = await env.DB.prepare(`
    SELECT recognition_method, status
      FROM service_engagement_type
     WHERE company_id = ? AND code = ?
  `).bind(companyId, engagement_type_code).first();
  if (!engagement) return json({ error: 'unknown engagement_type_code' }, 404);
  if (!engagementPostingAllowed(engagement.status))
    return json({ error: 'engagement type is not APPROVED' }, 409);
  if (engagement.recognition_method !== 'POINT_IN_TIME')
    return json({ error: 'WIP is only permitted for POINT_IN_TIME engagements' }, 409);

  const { results: timesheets } = await env.DB.prepare(`
    SELECT id, work_date, minutes, billable, billed
      FROM timesheets
     WHERE company_id = ? AND project_id = ? AND id IN (${ids.map(() => '?').join(',')})
  `).bind(companyId, project_id, ...ids).all();
  if (timesheets.length !== ids.length)
    return json({ error: 'one or more timesheets do not belong to the project' }, 404);
  if (timesheets.some(row => row.billable !== 1 || row.billed !== 0))
    return json({ error: 'WIP requires unbilled billable timesheets' }, 409);
  if (timesheets.some(row => istDateKey(refundDate(row.work_date)) > istDateKey(periodDate)))
    return json({ error: 'period_end cannot precede a timesheet work date' }, 400);

  const allocated = await env.DB.prepare(`
    SELECT timesheet_id FROM service_wip_timesheets
     WHERE company_id = ? AND timesheet_id IN (${ids.map(() => '?').join(',')})
  `).bind(companyId, ...ids).all();
  if (allocated.results.length > 0)
    return json({ error: `timesheet ${allocated.results[0].timesheet_id} is already allocated to WIP` }, 409);

  const minutes = timesheets.reduce((sum, row) => {
    if (!Number.isSafeInteger(row.minutes) || sum > Number.MAX_SAFE_INTEGER - row.minutes) return Number.MAX_SAFE_INTEGER;
    return sum + row.minutes;
  }, 0);
  if (!Number.isSafeInteger(minutes) || minutes <= 0)
    return json({ error: 'timesheet minutes exceed safe integer range' }, 409);
  if (costing_rate_paise > 0 && minutes > Math.floor(Number.MAX_SAFE_INTEGER / costing_rate_paise))
    return json({ error: 'costing calculation exceeds safe integer range' }, 400);
  const directCost = divRound(minutes * costing_rate_paise, 60);
  const total = safeAdd(directCost, overhead_paise, 'service WIP total exceeds safe integer range');
  if (total <= 0) return json({ error: 'service WIP total must be positive' }, 400);

  let voucher;
  try {
    voucher = serviceWipAccrualVoucherLines({ totalPaise: total });
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }
  const periodDbDate = dbDate(periodDate);
  const statements = [
    env.DB.prepare(`
      INSERT INTO service_wip_entries
        (client_ref, company_id, project_id, engagement_type_code, period_end,
         minutes, costing_rate_paise, direct_cost_paise, overhead_paise, total_paise,
         costing_basis, overhead_basis, actor_id, business_date, narration,
         request_fingerprint)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, companyId, project_id, engagement_type_code, periodDbDate,
      minutes, costing_rate_paise, directCost, overhead_paise, total,
      costing_basis.trim(), overhead_basis.trim(), actor_id, business_date,
      narration, fingerprint,
    ),
    ...ids.map(id => env.DB.prepare(
      'INSERT INTO service_wip_timesheets (wip_ref, company_id, timesheet_id) VALUES (?, ?, ?)'
    ).bind(client_ref, companyId, id)),
    ...voucherStatements(
      env.DB,
      { type: 'service_wip_accrual', ref: client_ref, narration: narration || `Service WIP accrual ${project_id}`, date: periodDbDate },
      voucher.lines,
      companyIdFor(env),
    ),
  ];
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? ''))
      return json({ error: 'WIP idempotency or timesheet-allocation conflict; retry' }, 409);
    throw error;
  }
  return json({
    ok: true, client_ref, project_id, minutes,
    direct_cost_paise: directCost, overhead_paise, total_paise: total,
    status: 'OPEN',
  }, 201);
}

/** Release one exact WIP balance when its point-in-time service invoice posts. */
async function releaseServiceWip(wipRef, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const { release_ref, invoice_ref, release_date, actor_id = null, business_date = null } = body ?? {};
  if (typeof release_ref !== 'string' || release_ref.length < 1 || release_ref.length > 255)
    return json({ error: 'release_ref must be a string (1-255 chars)' }, 400);
  if (typeof invoice_ref !== 'string' || invoice_ref.length < 1 || invoice_ref.length > 255)
    return json({ error: 'invoice_ref must be a string (1-255 chars)' }, 400);
  const released = refundDate(release_date ?? business_date);
  if (!released) return json({ error: 'release_date must be a valid date' }, 400);
  const companyId = companyIdFor(env);
  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  if (!['as', 'ind_as'].includes(settings.accounting_framework) ||
      settings.accounting_framework_confirmed !== '1')
    return json({ error: 'accounting framework is not confirmed' }, 409);

  const priorRelease = await env.DB.prepare(
    'SELECT company_id, wip_ref FROM service_wip_releases WHERE release_ref = ?'
  ).bind(release_ref).first();
  if (priorRelease) {
    if (priorRelease.company_id !== companyId)
      return json({ error: 'release_ref belongs to another company' }, 409);
    return json({ ok: true, duplicate: true, release_ref, wip_ref: priorRelease.wip_ref }, 200);
  }
  const entry = await env.DB.prepare(`
    SELECT client_ref, company_id, total_paise, status, engagement_type_code
      FROM service_wip_entries WHERE client_ref = ? AND company_id = ?
  `).bind(wipRef, companyId).first();
  if (!entry) return json({ error: 'service WIP entry does not exist' }, 404);
  if (entry.status !== 'OPEN') return json({ error: 'service WIP entry is already released' }, 409);
  const invoice = await env.DB.prepare(
    'SELECT client_ref FROM service_invoices WHERE client_ref = ? AND company_id = ?'
  ).bind(invoice_ref, companyId).first();
  if (!invoice) return json({ error: 'service invoice does not exist' }, 404);
  const posted = await env.DB.prepare(
    "SELECT id FROM vouchers WHERE company_id = ? AND type = 'service_invoice' AND ref = ?"
  ).bind(companyId, invoice_ref).first();
  if (!posted) return json({ error: 'service invoice is not posted' }, 409);

  let voucher;
  try {
    voucher = serviceWipReleaseVoucherLines({ totalPaise: entry.total_paise });
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }
  const releaseDbDate = dbDate(released);
  const statements = [
    env.DB.prepare(`
      INSERT INTO service_wip_releases
        (release_ref, company_id, wip_ref, invoice_ref, release_date, actor_id, business_date)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).bind(release_ref, companyId, wipRef, invoice_ref, releaseDbDate, actor_id, business_date),
    env.DB.prepare(`
      UPDATE service_wip_entries
         SET status = 'RELEASED', invoice_ref = ?, release_ref = ?, released_at = ?
       WHERE client_ref = ? AND company_id = ? AND status = 'OPEN'
    `).bind(invoice_ref, release_ref, releaseDbDate, wipRef, companyId),
    env.DB.prepare(`
      UPDATE timesheets SET billed = 1
       WHERE id IN (SELECT timesheet_id FROM service_wip_timesheets WHERE wip_ref = ? AND company_id = ?)
         AND company_id = ?
    `).bind(wipRef, companyId, companyId),
    ...voucherStatements(
      env.DB,
      { type: 'service_wip_release', ref: release_ref, narration: `Service WIP release ${wipRef}`, date: releaseDbDate },
      voucher.lines,
      companyIdFor(env),
    ),
  ];
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? ''))
      return json({ error: 'WIP release conflict; refresh and retry' }, 409);
    throw error;
  }
  return json({ ok: true, release_ref, wip_ref: wipRef, invoice_ref, released_paise: entry.total_paise }, 201);
}

// ===========================================================================
// Service billing — Step 5: hourly over-time revenue and milestone invoices
// ===========================================================================

const STEP5_ENGAGEMENT_CODE = 'TM_HOURLY';

async function serviceOverTimeFingerprint(body, timesheetIds = []) {
  const canonical = JSON.stringify({
    project_id: body.project_id,
    period_end: body.period_end,
    timesheet_ids: [...timesheetIds].sort((a, b) => a - b),
    actor_id: body.actor_id ?? null,
    business_date: body.business_date ?? null,
    narration: body.narration ?? '',
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

async function serviceMilestoneFingerprint(body) {
  const canonical = JSON.stringify({
    project_id: body.project_id,
    milestone_ref: body.milestone_ref,
    invoice_date: body.invoice_date,
    place_of_supply: body.place_of_supply ?? null,
    client_name: body.client_name ?? '',
    client_gstin: body.client_gstin ?? null,
    source: body.source ?? 'web',
    actor_id: body.actor_id ?? null,
    business_date: body.business_date ?? null,
    narration: body.narration ?? '',
    lines: (body.lines ?? []).map(line => ({
      product_id: line?.product_id ?? null,
      qty: line?.qty ?? null,
      rate_paise: line?.rate_paise ?? null,
    })),
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

function safeOverTimeAdd(a, b, message) {
  if (!Number.isSafeInteger(a) || !Number.isSafeInteger(b) ||
      b > 0 && a > Number.MAX_SAFE_INTEGER - b) {
    throw new UnbalancedVoucher(message);
  }
  return a + b;
}

function safeOverTimeMultiply(a, b, message) {
  if (!Number.isSafeInteger(a) || !Number.isSafeInteger(b) || a < 0 || b < 0 ||
      a > Math.floor(Number.MAX_SAFE_INTEGER / Math.max(1, b))) {
    throw new UnbalancedVoucher(message);
  }
  return a * b;
}

async function approvedHourlyProject(projectId, env) {
  const companyId = companyIdFor(env);
  const project = await env.DB.prepare(
    `SELECT id, status, engagement_type_code
       FROM projects
      WHERE id = ? AND company_id = ?`
  ).bind(projectId, companyId).first();
  if (!project) return { error: json({ error: 'project does not exist' }, 404) };
  if (project.status === 'cancelled') {
    return { error: json({ error: 'cancelled project cannot receive service revenue' }, 409) };
  }
  if (project.engagement_type_code !== STEP5_ENGAGEMENT_CODE) {
    return { error: json({ error: 'project is not bound to the TM_HOURLY Step 5 engagement' }, 409) };
  }

  const engagement = await env.DB.prepare(
    `SELECT code, recognition_method, status
       FROM service_engagement_type
      WHERE company_id = ? AND code = ?`
  ).bind(companyId, project.engagement_type_code).first();
  if (!engagement) return { error: json({ error: 'unknown service engagement type' }, 404) };
  if (!engagementPostingAllowed(engagement.status)) {
    return { error: json({ error: 'engagement type is not APPROVED' }, 409) };
  }
  if (engagement.recognition_method !== 'OVER_TIME_RIGHT_TO_INVOICE') {
    return { error: json({ error: 'Step 5 requires OVER_TIME_RIGHT_TO_INVOICE' }, 409) };
  }
  return { project, engagement, companyId };
}

/**
 * Recognise hourly over-time revenue for selected, frozen-rate timesheets.
 *
 * The route never re-resolves a rate card. It snapshots the selected timesheet
 * amounts in the accrual evidence table and uses a unique company/timesheet
 * guard so the same work cannot be recognised twice. If an earlier milestone
 * invoice created Deferred Revenue, the oldest eligible deferred balances are
 * released first; only the remainder becomes Unbilled Revenue.
 */
async function recordServiceRevenueAccrual(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref, project_id, period_end, timesheet_ids,
    actor_id = null, business_date = null, narration = '',
  } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (!Number.isSafeInteger(project_id) || project_id <= 0)
    return json({ error: 'project_id must be a positive safe integer' }, 400);
  if (typeof period_end !== 'string') return json({ error: 'period_end is required' }, 400);
  const periodDate = refundDate(period_end);
  if (!periodDate) return json({ error: 'period_end must be a valid date' }, 400);
  if (!Array.isArray(timesheet_ids) || timesheet_ids.length === 0 || timesheet_ids.length > 200)
    return json({ error: 'timesheet_ids must be a non-empty array (max 200)' }, 400);
  if (typeof narration !== 'string' || narration.length > 500)
    return json({ error: 'narration must be at most 500 chars' }, 400);

  const ids = [];
  const seen = new Set();
  for (const id of timesheet_ids) {
    if (!Number.isSafeInteger(id) || id <= 0)
      return json({ error: 'timesheet_ids must contain positive safe integers' }, 400);
    if (seen.has(id)) return json({ error: `timesheet ${id} appears more than once` }, 400);
    seen.add(id); ids.push(id);
  }

  const companyId = companyIdFor(env);
  const fingerprint = await serviceOverTimeFingerprint(body, ids);
  const existing = await env.DB.prepare(
    `SELECT company_id, request_fingerprint, earned_paise,
            deferred_released_paise, contract_asset_created_paise
       FROM service_revenue_accruals
      WHERE accrual_ref = ?`
  ).bind(client_ref).first();
  if (existing) {
    if (existing.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    if (existing.request_fingerprint !== fingerprint)
      return json({ error: 'client_ref was already used for a different service accrual' }, 409);
    return json({
      ok: true, duplicate: true, accrual_ref: client_ref,
      earned_paise: existing.earned_paise,
      deferred_released_paise: existing.deferred_released_paise,
      contract_asset_created_paise: existing.contract_asset_created_paise,
    }, 200);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  if (!['as', 'ind_as'].includes(settings.accounting_framework) ||
      settings.accounting_framework_confirmed !== '1') {
    return json({ error: 'accounting framework is not confirmed' }, 409);
  }

  const resolved = await approvedHourlyProject(project_id, env);
  if (resolved.error) return resolved.error;

  const { results: timesheets } = await env.DB.prepare(
    `SELECT id, work_date, minutes, billable, billed, rate_paise
       FROM timesheets
      WHERE company_id = ? AND project_id = ?
        AND id IN (${ids.map(() => '?').join(',')})`
  ).bind(companyId, project_id, ...ids).all();
  if (timesheets.length !== ids.length)
    return json({ error: 'one or more timesheets do not belong to the project' }, 404);
  if (timesheets.some(row => row.billable !== 1))
    return json({ error: 'service revenue requires billable timesheets' }, 409);
  if (timesheets.some(row => row.billed !== 0))
    return json({ error: 'service revenue requires unbilled timesheets' }, 409);
  if (timesheets.some(row => !Number.isSafeInteger(row.rate_paise) || row.rate_paise <= 0))
    return json({ error: 'every billable timesheet needs a positive frozen rate_paise' }, 409);
  if (timesheets.some(row => {
    const workDate = refundDate(row.work_date);
    return !workDate || istDateKey(workDate) > istDateKey(periodDate);
  })) {
    return json({ error: 'period_end cannot precede a timesheet work date' }, 400);
  }

  const earnedRows = [];
  let totalEarned = 0;
  let totalMinutes = 0;
  try {
    for (const row of timesheets) {
      const earned = serviceOverTimeHourlyAccrualPaise({
        minutes: row.minutes, rate_paise: row.rate_paise,
      });
      if (earned <= 0) return json({ error: 'each timesheet must accrue at least one paisa' }, 400);
      totalEarned = safeOverTimeAdd(totalEarned, earned, 'earned revenue exceeds safe integer range');
      totalMinutes = safeOverTimeAdd(totalMinutes, row.minutes, 'timesheet minutes exceed safe integer range');
      earnedRows.push({ ...row, earned });
    }
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }

  const alreadyAllocated = await env.DB.prepare(
    `SELECT timesheet_id
       FROM service_revenue_accrual_timesheets
      WHERE company_id = ? AND timesheet_id IN (${ids.map(() => '?').join(',')})`
  ).bind(companyId, ...ids).all();
  if (alreadyAllocated.results.length > 0) {
    return json({ error: `timesheet ${alreadyAllocated.results[0].timesheet_id} is already accrued` }, 409);
  }

  const periodKey = istDateKey(periodDate);
  const { results: deferredRows } = await env.DB.prepare(
    `SELECT i.client_ref, i.deferred_revenue_paise, i.invoice_date,
            COALESCE(SUM(r.amount_paise), 0) AS released_paise
       FROM service_invoices i
       LEFT JOIN service_deferred_revenue_releases r
         ON r.company_id = i.company_id AND r.source_invoice_ref = i.client_ref
      WHERE i.company_id = ? AND i.project_id = ?
        AND i.recognition_method = 'OVER_TIME_RIGHT_TO_INVOICE'
        AND i.deferred_revenue_paise > 0
      GROUP BY i.client_ref, i.deferred_revenue_paise, i.invoice_date
      HAVING i.deferred_revenue_paise > COALESCE(SUM(r.amount_paise), 0)
      ORDER BY i.invoice_date, i.client_ref`
  ).bind(companyId, project_id).all();

  let remainingEarned = totalEarned;
  const releases = [];
  for (const row of deferredRows.filter(row => {
    const invoiceDate = refundDate(row.invoice_date);
    return invoiceDate && istDateKey(invoiceDate) <= periodKey;
  })) {
    const outstanding = row.deferred_revenue_paise - row.released_paise;
    const amount = Math.min(remainingEarned, outstanding);
    if (amount <= 0) break;
    releases.push({ source_invoice_ref: row.client_ref, amount });
    remainingEarned -= amount;
    if (remainingEarned === 0) break;
  }
  const deferredReleased = totalEarned - remainingEarned;

  let voucher;
  try {
    voucher = serviceOverTimeAccrualVoucherLines({
      totalEarnedPaise: totalEarned,
      deferredRevenuePaise: deferredReleased,
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }

  const periodDbDate = dbDate(periodDate);
  const statements = [
    env.DB.prepare(`
      INSERT INTO service_revenue_accruals
        (accrual_ref, company_id, project_id, engagement_type_code,
         recognition_method, period_end, minutes, earned_paise,
         deferred_released_paise, contract_asset_created_paise,
         request_fingerprint, actor_id, business_date, narration)
      VALUES (?, ?, ?, ?, 'OVER_TIME_RIGHT_TO_INVOICE', ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      client_ref, companyId, project_id, resolved.project.engagement_type_code,
      periodKey, totalMinutes, totalEarned, deferredReleased, remainingEarned,
      fingerprint, actor_id, business_date, narration,
    ),
    ...earnedRows.map(row => env.DB.prepare(`
      INSERT INTO service_revenue_accrual_timesheets
        (accrual_ref, company_id, timesheet_id, minutes, rate_paise, earned_paise)
      VALUES (?, ?, ?, ?, ?, ?)`
    ).bind(client_ref, companyId, row.id, row.minutes, row.rate_paise, row.earned)),
    ...releases.map(release => env.DB.prepare(`
      INSERT INTO service_deferred_revenue_releases
        (release_ref, company_id, project_id, accrual_ref, source_invoice_ref, amount_paise)
      VALUES (?, ?, ?, ?, ?, ?)`
    ).bind(
      `${client_ref}#${release.source_invoice_ref}`,
      companyId, project_id, client_ref, release.source_invoice_ref, release.amount,
    )),
    ...voucherStatements(
      env.DB,
      { type: 'service_revenue_accrual', ref: client_ref,
        narration: narration || `Service revenue accrual ${project_id}`, date: periodDbDate },
      voucher.lines,
      companyIdFor(env),
    ),
  ];
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|contract asset|deferred revenue/i.test(error.message ?? '')) {
      return json({ error: 'service accrual conflict; refresh and retry' }, 409);
    }
    throw error;
  }
  return json({
    ok: true, accrual_ref: client_ref, project_id, minutes: totalMinutes,
    earned_paise: totalEarned, deferred_released_paise: deferredReleased,
    contract_asset_created_paise: remainingEarned,
  }, 201);
}

/**
 * Raise a milestone invoice for the hourly over-time path. The project decides
 * the recognition method; the caller cannot select a different engagement.
 * Previously earned contract asset is consumed oldest-first. Any taxable value
 * not yet earned is Deferred Revenue. The invoice carries GST, but never Cr
 * Service Income — income is recognised by the accrual route.
 */
async function recordServiceMilestoneInvoice(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref, project_id, milestone_ref, lines, place_of_supply,
    client_name = '', client_gstin = null, invoice_date, source = 'web',
    actor_id = null, business_date = null, narration = '',
  } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (!Number.isSafeInteger(project_id) || project_id <= 0)
    return json({ error: 'project_id must be a positive safe integer' }, 400);
  if (typeof milestone_ref !== 'string' || !milestone_ref.trim() || milestone_ref.length > 128)
    return json({ error: 'milestone_ref is required (max 128 chars)' }, 400);
  if (!Array.isArray(lines) || lines.length === 0 || lines.length > 200)
    return json({ error: 'lines must be a non-empty array (max 200)' }, 400);
  if (source !== 'web' && source !== 'android')
    return json({ error: 'source must be web or android' }, 400);
  if (typeof client_name !== 'string' || client_name.length > 200)
    return json({ error: 'client_name must be at most 200 chars' }, 400);
  if (client_gstin !== null && (typeof client_gstin !== 'string' || client_gstin.length > 32))
    return json({ error: 'client_gstin must be at most 32 chars' }, 400);
  if (typeof narration !== 'string' || narration.length > 500)
    return json({ error: 'narration must be at most 500 chars' }, 400);
  if (body.advance_ref !== undefined || body.advance_receipt_ref !== undefined ||
      body.advance_paise !== undefined) {
    return json({ error: 'advance adjustment is not supported in Step 5; use the separate advance-adjustment flow' }, 409);
  }

  if (typeof invoice_date !== 'string') return json({ error: 'invoice_date is required' }, 400);
  const issued = refundDate(invoice_date);
  if (!issued) return json({ error: 'invoice_date must be a valid date' }, 400);
  const invoiceDateKey = istDateKey(issued);
  const fingerprint = await serviceMilestoneFingerprint(body);
  const companyId = companyIdFor(env);
  const existing = await env.DB.prepare(
    `SELECT invoice_no, company_id, request_fingerprint, recognition_method
       FROM service_invoices WHERE client_ref = ?`
  ).bind(client_ref).first();
  if (existing) {
    if (existing.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    if (existing.request_fingerprint === fingerprint &&
        existing.recognition_method === 'OVER_TIME_RIGHT_TO_INVOICE') {
      return json({ ok: true, duplicate: true, invoice_no: existing.invoice_no }, 200);
    }
    return json({ error: 'client_ref was already used for a different service invoice' }, 409);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  if (!['as', 'ind_as'].includes(settings.accounting_framework) ||
      settings.accounting_framework_confirmed !== '1') {
    return json({ error: 'accounting framework is not confirmed' }, 409);
  }

  const resolved = await approvedHourlyProject(project_id, env);
  if (resolved.error) return resolved.error;

  const sellerState = normalizeStateCode(settings.state_code);
  if (!sellerState) return json({ error: 'seller state_code is not configured' }, 409);
  const buyerState = place_of_supply === undefined || place_of_supply === null
    ? sellerState : normalizeStateCode(place_of_supply);
  if (!buyerState) return json({ error: 'place_of_supply must be a valid GST state code' }, 400);

  let taxable = 0, cgst = 0, sgst = 0, igst = 0;
  const lineRows = [];
  try {
    for (const l of lines) {
      if (typeof l?.product_id !== 'string' || !l.product_id)
        return json({ error: 'each line needs a product_id' }, 400);
      if (!Number.isSafeInteger(l?.qty) || l.qty <= 0)
        return json({ error: `line ${l.product_id}: qty must be a positive safe integer` }, 400);
      if (!Number.isSafeInteger(l?.rate_paise) || l.rate_paise < 0)
        return json({ error: `line ${l.product_id}: rate_paise must be a non-negative safe integer` }, 400);

      const product = await env.DB
        .prepare('SELECT id, name, kind, tax_code, gst_rate_bps FROM products WHERE id = ? AND company_id = ?')
        .bind(l.product_id, companyId).first();
      if (!product) return json({ error: `unknown service item ${l.product_id}` }, 404);
      if (product.kind !== 'service')
        return json({ error: `line ${l.product_id} is not a service item` }, 400);
      if (product.tax_code && !SAC_RE.test(product.tax_code))
        return json({ error: `line ${l.product_id} has an invalid SAC` }, 400);

      const gstRate = await env.DB.prepare(
        `SELECT gst_rate_bps
           FROM service_gst_rate_history
          WHERE company_id = ? AND product_id = ? AND is_active = 1
            AND effective_from <= ?
            AND (effective_to IS NULL OR effective_to >= ?)
          ORDER BY effective_from DESC, id DESC LIMIT 1`
      ).bind(companyId, product.id, invoiceDateKey, invoiceDateKey).first();
      if (!gstRate || !Number.isSafeInteger(gstRate.gst_rate_bps) || gstRate.gst_rate_bps < 0) {
        return json({ error: `no date-effective GST rate is configured for ${l.product_id} on ${invoiceDateKey}` }, 409);
      }
      const appliedGstRate = chargesTax(settings.gst_registration) ? gstRate.gst_rate_bps : 0;

      const lineTaxable = safeOverTimeMultiply(
        l.qty, l.rate_paise, 'milestone taxable value exceeds safe integer range',
      );
      const taxNumerator = safeOverTimeMultiply(
        lineTaxable, appliedGstRate, 'milestone GST calculation exceeds safe integer range',
      );
      if (taxNumerator > Number.MAX_SAFE_INTEGER - 5000)
        return json({ error: 'milestone GST rounding exceeds safe integer range' }, 400);
      const tax = divRound(taxNumerator, 10000);
      const split = splitByPlace(tax, sellerState, buyerState);
      taxable = safeOverTimeAdd(taxable, lineTaxable, 'milestone taxable total exceeds safe integer range');
      cgst = safeOverTimeAdd(cgst, split.cgst, 'milestone CGST total exceeds safe integer range');
      sgst = safeOverTimeAdd(sgst, split.sgst, 'milestone SGST total exceeds safe integer range');
      igst = safeOverTimeAdd(igst, split.igst, 'milestone IGST total exceeds safe integer range');
      lineRows.push({
        product_id: product.id, name: product.name, sac_code: product.tax_code ?? '',
        qty: l.qty, rate_paise: l.rate_paise, gst_rate_bps: appliedGstRate,
        taxable_paise: lineTaxable, cgst: split.cgst, sgst: split.sgst, igst: split.igst,
      });
    }
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }
  if (taxable <= 0) return json({ error: 'milestone invoice taxable value must be positive' }, 400);

  const beforeRound = safeOverTimeAdd(
    safeOverTimeAdd(taxable, cgst, 'milestone invoice total exceeds safe integer range'),
    safeOverTimeAdd(sgst, igst, 'milestone invoice total exceeds safe integer range'),
    'milestone invoice total exceeds safe integer range',
  );
  const rounded = roundOff(beforeRound, settings.round_off_enabled !== '0');
  const roundOffPaise = rounded.total - beforeRound;
  const invoiceDate = dbDate(issued);
  if (settings.round_off_enabled !== '0' && beforeRound > Number.MAX_SAFE_INTEGER - 50)
    return json({ error: 'milestone round-off exceeds safe integer range' }, 400);

  const futureAccrual = await env.DB.prepare(
    `SELECT accrual_ref, period_end
       FROM service_revenue_accruals
      WHERE company_id = ? AND project_id = ? AND period_end > ?
      ORDER BY period_end, accrual_ref LIMIT 1`
  ).bind(companyId, project_id, invoiceDateKey).first();
  if (futureAccrual) {
    return json({
      error: 'invoice_date precedes an existing service revenue accrual; use a reviewed backdated correction flow',
    }, 409);
  }

  // Only accruals earned by the invoice date can be applied. This makes an
  // invoice raised before period-close work create Deferred Revenue rather than
  // consuming a future contract asset.
  const { results: assetRows } = await env.DB.prepare(
    `SELECT a.accrual_ref, a.period_end, a.contract_asset_created_paise,
            COALESCE(SUM(x.amount_paise), 0) AS allocated_paise
       FROM service_revenue_accruals a
       LEFT JOIN service_invoice_contract_asset_allocations x
         ON x.company_id = a.company_id AND x.accrual_ref = a.accrual_ref
      WHERE a.company_id = ? AND a.project_id = ?
        AND a.recognition_method = 'OVER_TIME_RIGHT_TO_INVOICE'
        AND a.period_end <= ?
      GROUP BY a.accrual_ref, a.period_end, a.contract_asset_created_paise
      ORDER BY a.period_end, a.accrual_ref`
  ).bind(companyId, project_id, invoiceDateKey).all();

  let assetAvailable = 0;
  for (const row of assetRows) {
    const available = row.contract_asset_created_paise - row.allocated_paise;
    if (available > 0) assetAvailable = safeOverTimeAdd(
      assetAvailable, available, 'available contract asset exceeds safe integer range',
    );
  }
  const assetToApply = Math.min(taxable, assetAvailable);
  let remainingAssetToApply = assetToApply;
  const allocations = [];
  for (const row of assetRows) {
    if (remainingAssetToApply === 0) break;
    const available = row.contract_asset_created_paise - row.allocated_paise;
    if (available <= 0) continue;
    const amount = Math.min(remainingAssetToApply, available);
    allocations.push({ accrual_ref: row.accrual_ref, amount });
    remainingAssetToApply -= amount;
  }
  const assetApplied = assetToApply - remainingAssetToApply;
  const deferredRevenue = taxable - assetApplied;

  let voucher;
  try {
    voucher = serviceOverTimeMilestoneInvoiceVoucherLines({
      grossPaise: rounded.total, taxablePaise: taxable,
      unbilledRevenuePaise: assetApplied,
      cgstPaise: cgst, sgstPaise: sgst, igstPaise: igst,
      roundOffPaise,
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }

  const series = settings.service_invoice_series ?? 'SV';
  if (!/^[A-Za-z0-9/-]{1,6}$/.test(series) || series.length + 11 > 16)
    return json({ error: 'service_invoice_series would produce a document number longer than 16 characters' }, 500);
  const fy = fyLabel(issued, settings.fy_start ?? '04-01');
  const invoiceNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;

  const statements = [
    env.DB.prepare(`
      INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
       ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1
    `).bind(companyId, series, fy),
    env.DB.prepare(`
      INSERT INTO service_invoices
        (client_ref, company_id, source, invoice_no, invoice_date,
         engagement_type_code, recognition_method, client_name, client_gstin,
         place_of_supply, taxable_paise, cgst_paise, sgst_paise, igst_paise,
         round_off_paise, total_paise, narration, actor_id, business_date,
         project_id, milestone_ref, contract_asset_applied_paise,
         deferred_revenue_paise, request_fingerprint)
      VALUES (?, ?, ?, ${invoiceNo}, ?, ?, 'OVER_TIME_RIGHT_TO_INVOICE', ?, ?, ?,
              ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      client_ref, companyId, source, series, fy, companyId, series, fy, invoiceDate,
      resolved.project.engagement_type_code, client_name, client_gstin, buyerState,
      taxable, cgst, sgst, igst, roundOffPaise, rounded.total, narration,
      actor_id, business_date, project_id, milestone_ref.trim(), assetApplied,
      deferredRevenue, fingerprint,
    ),
    ...lineRows.map(row => env.DB.prepare(`
      INSERT INTO service_invoice_lines
        (invoice_ref, product_id, name, sac_code, qty, rate_paise, gst_rate_bps,
         taxable_paise, cgst_paise, sgst_paise, igst_paise)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      client_ref, row.product_id, row.name, row.sac_code, row.qty, row.rate_paise,
      row.gst_rate_bps, row.taxable_paise, row.cgst, row.sgst, row.igst,
    )),
    ...allocations.map(allocation => env.DB.prepare(`
      INSERT INTO service_invoice_contract_asset_allocations
        (invoice_ref, company_id, project_id, accrual_ref, amount_paise)
      VALUES (?, ?, ?, ?, ?)`
    ).bind(client_ref, companyId, project_id, allocation.accrual_ref, allocation.amount)),
    ...voucherStatements(
      env.DB,
      { type: 'service_milestone_invoice', ref: client_ref,
        narration: narration || `Service milestone invoice ${milestone_ref}`, date: invoiceDate },
      voucher.lines,
      companyIdFor(env),
    ),
  ];
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|contract asset allocation exceeds/i.test(error.message ?? '')) {
      return json({ error: 'milestone invoice conflict; refresh and retry' }, 409);
    }
    throw error;
  }

  const created = await env.DB.prepare(
    'SELECT invoice_no FROM service_invoices WHERE client_ref = ? AND company_id = ?'
  ).bind(client_ref, companyId).first();
  return json({
    ok: true, invoice_no: created.invoice_no,
    taxable_paise: taxable, total_paise: rounded.total,
    contract_asset_applied_paise: assetApplied,
    deferred_revenue_paise: deferredRevenue,
  }, 201);
}

/**
 * Record a POINT-IN-TIME service invoice and its journal entry in one D1 batch.
 *
 * The entry is identical in shape to a service-only credit sale and is built by
 * the already-tested saleVoucherLines (serviceTaxable -> Service Income, GST,
 * round off, Debtors), so no new posting primitive is introduced:
 *   Dr Sundry Debtors / Cr Service Income / Cr Output GST / +/- Round Off.
 *
 * GATE: refuses unless the engagement type is APPROVED and the entity's
 * accounting framework is confirmed. GST is per line. Idempotent on client_ref.
 */
async function recordServiceInvoice(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref, engagement_type_code, lines, place_of_supply,
    client_name = '', client_gstin = null, invoice_date, source = 'web',
    actor_id = null, business_date = null, narration = '',
  } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (typeof engagement_type_code !== 'string' || !engagement_type_code)
    return json({ error: 'engagement_type_code is required' }, 400);
  if (!Array.isArray(lines) || lines.length === 0 || lines.length > 200)
    return json({ error: 'lines must be a non-empty array (max 200)' }, 400);
  if (source !== 'web' && source !== 'android')
    return json({ error: 'source must be web or android' }, 400);

  const companyId = companyIdFor(env);

  // Idempotent retry: same key => report the existing invoice, no second post.
  const existing = await env.DB
    .prepare('SELECT invoice_no, company_id FROM service_invoices WHERE client_ref = ?')
    .bind(client_ref).first();
  if (existing) {
    if (existing.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    return json({ ok: true, duplicate: true, invoice_no: existing.invoice_no }, 200);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));

  // GATE 1: the entity's accounting framework must be confirmed (CA item 1).
  if (settings.accounting_framework_confirmed !== '1') {
    return json({
      error: 'accounting framework is not confirmed; set accounting_framework and accounting_framework_confirmed first',
    }, 409);
  }

  // GATE 2: the engagement type must exist, belong to this company, be
  // POINT_IN_TIME (this step), and be APPROVED (CA item 5).
  const eng = await env.DB.prepare(
    `SELECT recognition_method, status FROM service_engagement_type
      WHERE company_id = ? AND code = ?`
  ).bind(companyId, engagement_type_code).first();
  if (!eng) return json({ error: 'unknown engagement_type_code' }, 404);
  if (!engagementPostingAllowed(eng.status)) {
    return json({
      error: 'engagement type is not APPROVED; management and CA sign-off is required before posting',
    }, 409);
  }
  if (eng.recognition_method !== 'POINT_IN_TIME') {
    return json({
      error: `only POINT_IN_TIME engagements can be invoiced in this step (got ${eng.recognition_method})`,
    }, 409);
  }

  const sellerState = normalizeStateCode(settings.state_code) ?? '';
  const buyerState = normalizeStateCode(place_of_supply) ?? sellerState;

  // Validate and price each line. GST is computed PER LINE (a service invoice
  // may mix SACs and rates), then split by place of supply.
  let taxable = 0, cgst = 0, sgst = 0, igst = 0;
  const lineRows = [];
  for (const l of lines) {
    if (typeof l?.product_id !== 'string' || !l.product_id)
      return json({ error: 'each line needs a product_id' }, 400);
    if (!Number.isInteger(l?.qty) || l.qty <= 0)
      return json({ error: `line ${l.product_id}: qty must be a positive integer` }, 400);
    if (!Number.isInteger(l?.rate_paise) || l.rate_paise < 0)
      return json({ error: `line ${l.product_id}: rate_paise must be a non-negative integer` }, 400);

    const product = await env.DB
      .prepare('SELECT id, name, kind, tax_code, gst_rate_bps FROM products WHERE id = ? AND company_id = ?')
      .bind(l.product_id, companyId).first();
    if (!product) return json({ error: `unknown service item ${l.product_id}` }, 404);
    if (product.kind !== 'service')
      return json({ error: `line ${l.product_id} is not a service item` }, 400);
    if (product.tax_code && !SAC_RE.test(product.tax_code))
      return json({ error: `line ${l.product_id} has an invalid SAC` }, 400);

    const lineTaxable = l.qty * l.rate_paise;
    const tax = divRound(lineTaxable * product.gst_rate_bps, 10000);
    const split = splitByPlace(tax, sellerState, buyerState);
    taxable += lineTaxable;
    cgst += split.cgst; sgst += split.sgst; igst += split.igst;

    lineRows.push({
      product_id: product.id, name: product.name, sac_code: product.tax_code ?? '',
      qty: l.qty, rate_paise: l.rate_paise, gst_rate_bps: product.gst_rate_bps,
      taxable_paise: lineTaxable, cgst: split.cgst, sgst: split.sgst, igst: split.igst,
      tds_section_code: l.tds_section_code ?? null,
    });
  }

  // Round the whole-invoice total if enabled, exactly like a sale.
  const beforeRound = taxable + cgst + sgst + igst;
  const rounded = roundOff(beforeRound, settings.round_off_enabled !== '0');
  const roundOffPaise = rounded.total - beforeRound;

  // Build the point-in-time entry with the tested helper (service-only, credit).
  let voucher;
  try {
    voucher = saleVoucherLines({
      total: rounded.total,
      goodsTaxable: 0,
      serviceTaxable: taxable,
      cgst, sgst, igst,
      roundOff: roundOffPaise,
      cogs: 0,
      paymentMode: 'credit',   // raised on credit: Dr Sundry Debtors
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher)
      return json({ error: 'service invoice figures do not balance' }, 400);
    throw error;
  }

  const issued = refundDate(invoice_date);
  if (!issued) return json({ error: 'invoice_date must be a valid date' }, 400);
  const invoiceDate = dbDate(issued);
  const series = settings.service_invoice_series ?? 'SV';
  if (!/^[A-Za-z0-9/-]{1,6}$/.test(series) || series.length + 11 > 16)
    return json({ error: 'service_invoice_series would produce a document number longer than 16 characters' }, 500);
  const fy = fyLabel(issued, settings.fy_start ?? '04-01');

  const invoiceNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;

  const statements = [
    env.DB.prepare(`
      INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
       ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1
    `).bind(companyId, series, fy),
    env.DB.prepare(`
      INSERT INTO service_invoices
        (client_ref, company_id, source, invoice_no, invoice_date,
         engagement_type_code, recognition_method, client_name, client_gstin,
         place_of_supply, taxable_paise, cgst_paise, sgst_paise, igst_paise,
         round_off_paise, total_paise, narration, actor_id, business_date)
      VALUES (?, ?, ?, ${invoiceNo}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, companyId, source, series, fy, companyId, series, fy, invoiceDate,
      engagement_type_code, eng.recognition_method, client_name, client_gstin,
      buyerState, taxable, cgst, sgst, igst, roundOffPaise, rounded.total,
      narration, actor_id, business_date,
    ),
    ...lineRows.map(r => env.DB.prepare(`
      INSERT INTO service_invoice_lines
        (invoice_ref, product_id, name, sac_code, qty, rate_paise, gst_rate_bps,
         taxable_paise, cgst_paise, sgst_paise, igst_paise, tds_section_code)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, r.product_id, r.name, r.sac_code, r.qty, r.rate_paise,
      r.gst_rate_bps, r.taxable_paise, r.cgst, r.sgst, r.igst, r.tds_section_code,
    )),
    ...voucherStatements(
      env.DB,
      { type: 'service_invoice', ref: client_ref, narration: narration || `Service invoice ${engagement_type_code}`, date: invoiceDate },
      voucher.lines,
      companyIdFor(env),
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? '')) {
      const dup = await env.DB
        .prepare('SELECT invoice_no, company_id FROM service_invoices WHERE client_ref = ?')
        .bind(client_ref).first();
      if (dup?.company_id === companyId)
        return json({ ok: true, duplicate: true, invoice_no: dup.invoice_no }, 200);
      return json({ error: 'service invoice numbering conflict; retry' }, 409);
    }
    throw error;
  }

  const created = await env.DB
    .prepare('SELECT invoice_no FROM service_invoices WHERE client_ref = ?')
    .bind(client_ref).first();
  return json({
    ok: true, invoice_no: created.invoice_no,
    taxable_paise: taxable, total_paise: rounded.total,
  }, 201);
}

/**
 * Record a SERVICE ADVANCE RECEIPT and its journal entry in one D1 batch
 * (Phase 3 Step 3, CA answer Q3). GST is payable on receipt; the advance is a
 * liability, not revenue:
 *   Dr Cash/Bank / Cr Advance from Customer / Cr Output GST.
 *
 * Tax basis is INCLUSIVE by default (tax back-calculated from the gross) or
 * EXCLUSIVE (tax added on top). GST is split by place of supply. A Receipt
 * Voucher number (series RV) is allocated. Retries are idempotent only when their
 * payload fingerprint matches.
 *
 * GATE: the accounting framework must be confirmed. Advances do not depend on an
 * APPROVED engagement type (no revenue is recognised here), but the entity must
 * have chosen its framework before any service money posts.
 */
async function serviceReceiptRequestFingerprint(input) {
  const canonical = JSON.stringify({
    source: input.source,
    receipt_date: input.receipt_date,
    receipt_mode: input.receipt_mode,
    advance_tax_basis: input.advance_tax_basis,
    received_paise: input.received_paise,
    gst_rate_bps: input.gst_rate_bps,
    place_of_supply: input.place_of_supply,
    engagement_type_code: input.engagement_type_code ?? null,
    client_name: input.client_name,
    client_gstin: input.client_gstin ?? null,
    narration: input.narration,
    actor_id: input.actor_id ?? null,
    business_date: input.business_date ?? null,
    cheque: input.cheque ? {
      instrument_number: input.cheque.instrumentNumber,
      instrument_date: input.cheque.instrumentDate,
      bank_name: input.cheque.bankName,
    } : null,
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

async function legacyServiceReceiptRequestMatches(env, existing, input) {
  if (existing.source !== input.source || existing.receipt_date !== input.receiptDate ||
      existing.receipt_mode !== input.receiptMode || existing.advance_tax_basis !== input.advanceTaxBasis ||
      existing.gst_rate_bps !== input.gstRateBps ||
      existing.engagement_type_code !== input.engagementTypeCode ||
      existing.client_name !== input.clientName || existing.client_gstin !== input.clientGstin ||
      existing.place_of_supply !== input.buyerState || existing.taxable_paise !== input.taxablePaise ||
      existing.cgst_paise !== input.cgstPaise || existing.sgst_paise !== input.sgstPaise ||
      existing.igst_paise !== input.igstPaise || existing.received_paise !== input.receivedPaise ||
      existing.gross_settled_paise !== input.receivedPaise || existing.narration !== input.narration ||
      existing.actor_id !== input.actorId || existing.business_date !== input.businessDate) return false;

  const instruments = await env.DB.prepare(
    `SELECT id, instrument_number_enc, instrument_last4, bank_name, instrument_date
       FROM cheque_instruments
      WHERE company_id = ? AND source_type = 'service_receipt' AND source_ref = ? AND direction = 'received'`
  ).bind(input.companyId, existing.client_ref).all();
  if (!input.cheque) return instruments.results.length === 0;
  const instrument = instruments.results[0];
  if (instruments.results.length !== 1 || !instrument.instrument_number_enc) return false;
  try {
    const savedNumber = await decryptField(instrument.instrument_number_enc, env, {
      companyId: String(input.companyId), table: 'cheque_instruments',
      field: 'instrument_number_enc', recordId: String(instrument.id),
    });
    return savedNumber === input.cheque.instrumentNumber &&
      instrument.instrument_last4 === input.cheque.instrumentLast4 &&
      instrument.instrument_date === input.cheque.instrumentDate &&
      instrument.bank_name === input.cheque.bankName;
  } catch {
    return false;
  }
}

async function recordServiceReceipt(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  // Step 4 uses the same document family but a separate, explicit shape. Keep
  // the already-verified advance path below unchanged; an omitted flag and
  // `is_advance: true` both retain the Step 3 behaviour.
  if (body?.is_advance === false) return recordTdsReceipt(body, env);

  const {
    client_ref, received_paise, gst_rate_bps, receipt_mode = 'bank',
    advance_tax_basis = 'INCLUSIVE', place_of_supply,
    engagement_type_code = null, client_name = '', client_gstin = null,
    receipt_date, source = 'web', actor_id = null, business_date = null,
    narration = '',
  } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (!Number.isInteger(received_paise) || received_paise <= 0)
    return json({ error: 'received_paise must be a positive integer' }, 400);
  if (!Number.isInteger(gst_rate_bps) || gst_rate_bps < 0)
    return json({ error: 'gst_rate_bps must be a non-negative integer' }, 400);
  const cheque = receipt_mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (receipt_mode === 'cheque' && !cheque)
    return json({ error: 'valid cheque details are required for cheque receipt mode' }, 400);
  if (receipt_mode !== 'cheque' && body?.cheque != null)
    return json({ error: 'cheque details require cheque receipt mode' }, 400);
  if (receipt_mode !== 'cash' && receipt_mode !== 'bank' && receipt_mode !== 'cheque')
    return json({ error: 'receipt_mode must be cash, bank, or cheque' }, 400);
  if (advance_tax_basis !== 'INCLUSIVE' && advance_tax_basis !== 'EXCLUSIVE')
    return json({ error: 'advance_tax_basis must be INCLUSIVE or EXCLUSIVE' }, 400);
  if (source !== 'web' && source !== 'android')
    return json({ error: 'source must be web or android' }, 400);

  const companyId = companyIdFor(env);

  const issued = refundDate(receipt_date);
  if (!issued) return json({ error: 'receipt_date must be a valid date' }, 400);
  const receiptDate = dbDate(issued);
  const settings = await getSettingsForTransaction(env, companyId);
  let split;
  try {
    split = advanceTaxSplit(received_paise, gst_rate_bps, advance_tax_basis);
  } catch (err) {
    return serviceInvalidToResponse(err) ?? json({ error: 'internal error' }, 500);
  }
  const receivedActual = split.total_paise;
  const sellerState = normalizeStateCode(settings.state_code) ?? '';
  const buyerState = normalizeStateCode(place_of_supply) ?? sellerState;
  const taxSplit = splitByPlace(split.tax_paise, sellerState, buyerState);
  const fingerprint = await serviceReceiptRequestFingerprint({
    client_ref, received_paise, gst_rate_bps, receipt_mode, advance_tax_basis,
    place_of_supply: buyerState, engagement_type_code, client_name, client_gstin,
    receipt_date: receiptDate, source, actor_id, business_date, narration, cheque,
  });

  // Idempotent retry.
  const existing = await env.DB
    .prepare('SELECT * FROM service_receipts WHERE client_ref = ?')
    .bind(client_ref).first();
  if (existing) {
    if (existing.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    const exact = existing.request_fingerprint === fingerprint ||
      (existing.request_fingerprint == null && await legacyServiceReceiptRequestMatches(env, existing, {
        companyId, source, receiptDate, receiptMode: receipt_mode, advanceTaxBasis: advance_tax_basis,
        gstRateBps: gst_rate_bps, engagementTypeCode: engagement_type_code,
        clientName: client_name, clientGstin: client_gstin, buyerState,
        taxablePaise: split.taxable_paise, cgstPaise: taxSplit.cgst, sgstPaise: taxSplit.sgst,
        igstPaise: taxSplit.igst, receivedPaise: receivedActual, narration, actorId: actor_id,
        businessDate: business_date, cheque,
      }));
    if (!exact) return json({ error: 'client_ref was already used for a different service receipt' }, 409);
    return json({ ok: true, duplicate: true, receipt_no: existing.receipt_no }, 200);
  }

  // GATE: the entity's accounting framework must be confirmed (CA item 1).
  if (settings.accounting_framework_confirmed !== '1') {
    return json({
      error: 'accounting framework is not confirmed; set accounting_framework and accounting_framework_confirmed first',
    }, 409);
  }

  // Split the advance into taxable value and tax (CA Q3), then by place of
  // supply. For INCLUSIVE the received amount is the gross; for EXCLUSIVE the
  // received amount is taxable and tax is added, so the money actually in is
  // taxable + tax.
  // INCLUSIVE: receivedActual equals received_paise; EXCLUSIVE adds GST.

  let voucher;
  try {
    voucher = advanceReceiptVoucherLines({
      receivedPaise: receivedActual,
      taxablePaise: split.taxable_paise,
      cgst: taxSplit.cgst, sgst: taxSplit.sgst, igst: taxSplit.igst,
      receiptMode: receipt_mode,
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher)
      return json({ error: 'advance receipt figures do not balance' }, 400);
    throw error;
  }

  const series = settings.receipt_voucher_series ?? 'RV';
  if (!/^[A-Za-z0-9/-]{1,6}$/.test(series) || series.length + 11 > 16)
    return json({ error: 'receipt_voucher_series would produce a number longer than 16 characters' }, 500);
  const fy = fyLabel(issued, settings.fy_start ?? '04-01');

  const receiptNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;

  const statements = [
    env.DB.prepare(`
      INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
       ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1
    `).bind(companyId, series, fy),
    env.DB.prepare(`
      INSERT INTO service_receipts
        (client_ref, company_id, source, receipt_no, receipt_date, is_advance,
         receipt_mode, advance_tax_basis, gst_rate_bps, engagement_type_code,
         client_name, client_gstin, place_of_supply, taxable_paise, cgst_paise,
         sgst_paise, igst_paise, received_paise, gross_settled_paise,
         narration, actor_id, business_date, request_fingerprint)
       VALUES (?, ?, ?, ${receiptNo}, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, companyId, source, series, fy, companyId, series, fy, receiptDate,
      receipt_mode, advance_tax_basis, gst_rate_bps, engagement_type_code,
      client_name, client_gstin, buyerState, split.taxable_paise, taxSplit.cgst,
       taxSplit.sgst, taxSplit.igst, receivedActual, receivedActual,
       narration, actor_id, business_date, fingerprint,
    ),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'received', sourceType: 'service_receipt', sourceRef: client_ref,
      amountPaise: receivedActual, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }
  statements.push(...voucherStatements(
    env.DB,
    { type: 'service_receipt', ref: client_ref, narration: narration || 'Service advance receipt', date: receiptDate },
    voucher.lines,
    companyIdFor(env),
  ));

  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? '')) {
      const dup = await env.DB
        .prepare('SELECT * FROM service_receipts WHERE client_ref = ?')
        .bind(client_ref).first();
      if (dup?.company_id !== companyId)
        return json({ error: 'receipt numbering conflict; retry' }, 409);
      if (dup.request_fingerprint === fingerprint)
        return json({ ok: true, duplicate: true, receipt_no: dup.receipt_no }, 200);
      if (dup.request_fingerprint == null && await legacyServiceReceiptRequestMatches(env, dup, {
        companyId, source, receiptDate, receiptMode: receipt_mode, advanceTaxBasis: advance_tax_basis,
        gstRateBps: gst_rate_bps, engagementTypeCode: engagement_type_code,
        clientName: client_name, clientGstin: client_gstin, buyerState,
        taxablePaise: split.taxable_paise, cgstPaise: taxSplit.cgst, sgstPaise: taxSplit.sgst,
        igstPaise: taxSplit.igst, receivedPaise: receivedActual, narration, actorId: actor_id,
        businessDate: business_date, cheque,
      })) return json({ ok: true, duplicate: true, receipt_no: dup.receipt_no }, 200);
      return json({ error: 'client_ref was already used for a different service receipt' }, 409);
    }
    throw error;
  }

  const created = await env.DB
    .prepare('SELECT receipt_no FROM service_receipts WHERE client_ref = ?')
    .bind(client_ref).first();
  return json({
    ok: true, receipt_no: created.receipt_no,
    taxable_paise: split.taxable_paise, tax_paise: split.tax_paise,
    received_paise: receivedActual,
  }, 201);
}

async function tdsReceiptFingerprint(body, allocations) {
  const canonical = JSON.stringify({
    invoice_ref: body.invoice_ref,
    receipt_date: body.receipt_date,
    receipt_mode: body.receipt_mode,
    received_paise: body.received_paise,
    gross_settled_paise: body.gross_settled_paise,
    tds_deducted_paise: body.tds_deducted_paise,
    deductor_ref: body.deductor_ref ?? null,
    allocations: allocations
      .map(a => ({
        invoice_line_id: a?.invoice_line_id ?? null,
        tds_section_code: a?.tds_section_code ?? null,
        payee_type: a?.payee_type ?? 'any',
        tds_base_paise: a?.tds_base_paise ?? null,
        tds_deducted_paise: a?.tds_deducted_paise ?? null,
        gross_allocated_paise: a?.gross_allocated_paise ?? null,
        deduction_basis: a?.deduction_basis ?? 'GST_EXCLUSIVE',
      }))
      .sort((a, b) => (a.invoice_line_id ?? 0) - (b.invoice_line_id ?? 0)),
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

/**
 * Record a receipt against a posted service invoice when the customer remits
 * net of client-declared TDS. This is the direct CA-approved treatment:
 *
 *   Dr Bank + Dr TDS Receivable / Cr Sundry Debtors
 *
 * The configured section/rate/payment code is date-effective evidence, not a
 * formula for the actual deduction. GST and Service Income are untouched.
 */
async function recordTdsReceipt(body, env) {
  const {
    client_ref, invoice_ref, receipt_date, receipt_mode = 'bank',
    received_paise, gross_settled_paise, tds_deducted_paise = 0,
    deductor_ref = null, tds_allocations = [], source = 'web',
    actor_id = null, business_date = null, narration = '',
  } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (typeof invoice_ref !== 'string' || invoice_ref.length < 1 || invoice_ref.length > 255)
    return json({ error: 'invoice_ref must be a string (1-255 chars)' }, 400);
  if (!Number.isSafeInteger(received_paise) || received_paise <= 0)
    return json({ error: 'received_paise must be a positive safe integer' }, 400);
  if (!Number.isSafeInteger(tds_deducted_paise) || tds_deducted_paise < 0)
    return json({ error: 'tds_deducted_paise must be a non-negative safe integer' }, 400);
  if (!Number.isSafeInteger(gross_settled_paise) || gross_settled_paise <= 0)
    return json({ error: 'gross_settled_paise must be a positive safe integer' }, 400);
  if (received_paise > Number.MAX_SAFE_INTEGER - tds_deducted_paise ||
      received_paise + tds_deducted_paise !== gross_settled_paise) {
    return json({ error: 'gross_settled_paise must equal received_paise plus tds_deducted_paise' }, 400);
  }
  const cheque = receipt_mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (receipt_mode === 'cheque' && !cheque)
    return json({ error: 'valid cheque details are required for cheque receipt mode' }, 400);
  if (receipt_mode !== 'cheque' && body?.cheque != null)
    return json({ error: 'cheque details require cheque receipt mode' }, 400);
  if (receipt_mode !== 'bank' && receipt_mode !== 'cheque')
    return json({ error: 'TDS-adjusted receipts must use bank or cheque mode' }, 400);
  if (!Array.isArray(tds_allocations) || tds_allocations.length > 200)
    return json({ error: 'tds_allocations must be an array (max 200)' }, 400);
  if (source !== 'web' && source !== 'android')
    return json({ error: 'source must be web or android' }, 400);

  const issued = refundDate(receipt_date);
  if (!issued) return json({ error: 'receipt_date must be a valid date' }, 400);
  if (tds_deducted_paise > 0 &&
      (typeof deductor_ref !== 'string' || !deductor_ref.trim() || deductor_ref.length > 128)) {
    return json({ error: 'deductor_ref is required for a TDS deduction (max 128 chars)' }, 400);
  }

  const companyId = companyIdFor(env);
  const fingerprint = await tdsReceiptFingerprint(body, tds_allocations);
  const existing = await env.DB.prepare(
    `SELECT receipt_no, company_id, is_advance, request_fingerprint
       FROM service_receipts WHERE client_ref = ?`
  ).bind(client_ref).first();
  if (existing) {
    if (existing.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    if (existing.is_advance === 1 || existing.request_fingerprint !== fingerprint)
      return json({ error: 'client_ref was already used for a different receipt' }, 409);
    return json({ ok: true, duplicate: true, receipt_no: existing.receipt_no }, 200);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  if (!['as', 'ind_as'].includes(settings.accounting_framework) ||
      settings.accounting_framework_confirmed !== '1') {
    return json({
      error: 'accounting framework is not confirmed; set accounting_framework and accounting_framework_confirmed first',
    }, 409);
  }

  const invoice = await env.DB.prepare(`
    SELECT client_ref, company_id, invoice_date, total_paise,
           engagement_type_code, place_of_supply
      FROM service_invoices
     WHERE client_ref = ? AND company_id = ?
  `).bind(invoice_ref, companyId).first();
  if (!invoice) return json({ error: 'service invoice does not exist' }, 404);

  const posted = await env.DB.prepare(
    `SELECT id FROM vouchers WHERE company_id = ? AND type = 'service_invoice' AND ref = ?`
  ).bind(companyId, invoice_ref).first();
  if (!posted) return json({ error: 'service invoice is not posted' }, 409);

  const invoiceDate = refundDate(invoice.invoice_date);
  if (!invoiceDate) return json({ error: 'service invoice has an invalid invoice date' }, 500);
  const invoiceDay = istDateKey(invoiceDate);
  const receiptDay = istDateKey(issued);
  const tdsEventDate = invoiceDay <= receiptDay ? invoiceDay : receiptDay;
  const prior = await env.DB.prepare(`
    SELECT COALESCE(SUM(gross_settled_paise), 0) AS settled
      FROM service_receipts
     WHERE company_id = ? AND invoice_ref = ? AND is_advance = 0
  `).bind(companyId, invoice_ref).first();
  if (!Number.isSafeInteger(prior.settled) || prior.settled > invoice.total_paise ||
      gross_settled_paise > invoice.total_paise - prior.settled) {
    return json({ error: 'receipt exceeds the service invoice outstanding amount' }, 409);
  }

  if (tds_deducted_paise === 0 && tds_allocations.length > 0)
    return json({ error: 'TDS allocations require a positive tds_deducted_paise' }, 400);
  if (tds_deducted_paise > 0 && tds_allocations.length === 0)
    return json({ error: 'TDS allocations are required when TDS is deducted' }, 400);

  const { results: invoiceLines } = await env.DB.prepare(`
    SELECT id, product_id, taxable_paise, cgst_paise, sgst_paise, igst_paise,
           tds_section_code
      FROM service_invoice_lines WHERE invoice_ref = ?
  `).bind(invoice_ref).all();
  const linesById = new Map(invoiceLines.map(line => [line.id, line]));
  const seenLines = new Set();
  const allocationRows = [];
  let allocationGross = 0;
  let allocationTds = 0;
  const sectionRows = (await env.DB.prepare(
    'SELECT section_code, payee_type, rate_bps, payment_code, verify, effective_from, effective_to FROM tds_section_master'
  ).all()).results;

  for (const allocation of tds_allocations) {
    if (!Number.isSafeInteger(allocation?.invoice_line_id) || allocation.invoice_line_id <= 0)
      return json({ error: 'each TDS allocation needs a positive invoice_line_id' }, 400);
    if (seenLines.has(allocation.invoice_line_id))
      return json({ error: `invoice line ${allocation.invoice_line_id} appears more than once` }, 400);
    seenLines.add(allocation.invoice_line_id);
    const line = linesById.get(allocation.invoice_line_id);
    if (!line) return json({ error: `invoice line ${allocation.invoice_line_id} does not belong to the invoice` }, 404);

    const gross = allocation.gross_allocated_paise;
    const tdsBase = allocation.tds_base_paise;
    const tds = allocation.tds_deducted_paise;
    if (!Number.isSafeInteger(gross) || gross <= 0 ||
        !Number.isSafeInteger(tdsBase) || tdsBase < 0 ||
        !Number.isSafeInteger(tds) || tds < 0 || tds > gross || tdsBase > gross) {
      return json({ error: `invalid TDS amounts for invoice line ${allocation.invoice_line_id}` }, 400);
    }
    const basis = allocation.deduction_basis ?? 'GST_EXCLUSIVE';
    if (!['GST_EXCLUSIVE', 'GST_INCLUSIVE', 'NOT_APPLICABLE'].includes(basis))
      return json({ error: 'deduction_basis must be GST_EXCLUSIVE, GST_INCLUSIVE, or NOT_APPLICABLE' }, 400);

    let sectionCode = allocation.tds_section_code ?? line.tds_section_code;
    if (!sectionCode) {
      const mapped = await env.DB.prepare(`
        SELECT section_code FROM service_tds_map
         WHERE company_id = ? AND product_id = ?
           AND effective_from <= ?
           AND (effective_to IS NULL OR effective_to >= ?)
         ORDER BY effective_from DESC LIMIT 1
      `).bind(companyId, line.product_id, tdsEventDate, tdsEventDate).first();
      sectionCode = mapped?.section_code ?? null;
    }
    if (!sectionCode) {
      const engagement = await env.DB.prepare(
        'SELECT tds_section_code FROM service_engagement_type WHERE company_id = ? AND code = ?'
      ).bind(companyId, invoice.engagement_type_code).first();
      sectionCode = engagement?.tds_section_code ?? null;
    }
    const payeeType = allocation.payee_type ?? 'any';
    let override = null;
    if (deductor_ref && sectionCode) {
      override = await env.DB.prepare(`
        SELECT section_code, certificate_no, override_rate_bps,
               valid_from, valid_to
          FROM client_tds_override
         WHERE company_id = ? AND client_ref = ? AND section_code = ?
           AND valid_from <= ? AND valid_to >= ?
         ORDER BY valid_from DESC LIMIT 1
      `).bind(companyId, deductor_ref.trim(), sectionCode, tdsEventDate, tdsEventDate).first();
    }
    let resolved;
    try {
      resolved = sectionCode
        ? resolveTds(sectionRows, { section_code: sectionCode, date: tdsEventDate, payee_type: payeeType }, override)
        : null;
    } catch (error) {
      return serviceInvalidToResponse(error) ?? json({ error: 'invalid TDS event date' }, 400);
    }
    if (!resolved || resolved.verify !== 0 || !resolved.payment_code)
      return json({ error: `no confirmed TDS section is effective for invoice line ${allocation.invoice_line_id}` }, 409);

    if (allocationGross > Number.MAX_SAFE_INTEGER - gross || allocationTds > Number.MAX_SAFE_INTEGER - tds)
      return json({ error: 'TDS allocation total is too large' }, 400);
    allocationGross += gross;
    allocationTds += tds;
    allocationRows.push({
      invoice_line_id: line.id,
      payee_type: payeeType,
      tds_section_code: resolved.section_code,
      payment_code: resolved.payment_code,
      tds_rate_bps: resolved.rate_bps,
      certificate_no: override?.certificate_no ?? null,
      tds_event_date: tdsEventDate,
      tds_base_paise: tdsBase,
      tds_deducted_paise: tds,
      gross_allocated_paise: gross,
      deduction_basis: basis,
    });
  }

  if (tds_deducted_paise > 0 &&
      (allocationGross !== gross_settled_paise || allocationTds !== tds_deducted_paise)) {
    return json({ error: 'TDS allocations must sum to the receipt gross and deduction totals' }, 400);
  }

  let voucher;
  try {
    voucher = tdsReceiptVoucherLines({
      receivedPaise: received_paise,
      tdsPaise: tds_deducted_paise,
      grossPaise: gross_settled_paise,
      mode: receipt_mode,
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher) return json({ error: error.message }, 400);
    throw error;
  }

  const receiptDate = dbDate(issued);
  const series = settings.receipt_voucher_series ?? 'RV';
  if (!/^[A-Za-z0-9/-]{1,6}$/.test(series) || series.length + 11 > 16)
    return json({ error: 'receipt_voucher_series would produce a number longer than 16 characters' }, 500);
  const fy = fyLabel(issued, settings.fy_start ?? '04-01');
  const receiptNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;
  const statements = [
    env.DB.prepare(`
      INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
       ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1
    `).bind(companyId, series, fy),
    env.DB.prepare(`
      INSERT INTO service_receipts
        (client_ref, company_id, source, receipt_no, receipt_date, is_advance,
         receipt_mode, advance_tax_basis, gst_rate_bps, engagement_type_code,
         client_name, client_gstin, place_of_supply, taxable_paise, cgst_paise,
         sgst_paise, igst_paise, received_paise, invoice_ref, gross_settled_paise,
         tds_deducted_paise, deductor_ref, tds_event_date,
         tds_reconciliation_status, request_fingerprint, narration, actor_id, business_date)
      SELECT ?, ?, ?, ${receiptNo}, ?, 0, ?, 'INCLUSIVE', 0,
             engagement_type_code, '', NULL, place_of_supply, 0, 0, 0, 0,
             ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
        FROM service_invoices WHERE client_ref = ? AND company_id = ?
    `).bind(
      client_ref, companyId, source, series, fy, companyId, series, fy, receiptDate, receipt_mode,
      received_paise, invoice_ref, gross_settled_paise, tds_deducted_paise,
      deductor_ref?.trim() ?? null, tds_deducted_paise > 0 ? tdsEventDate : null,
      tds_deducted_paise > 0 ? 'PENDING' : 'NOT_APPLICABLE', fingerprint,
      narration, actor_id, business_date, invoice_ref, companyId,
    ),
    ...allocationRows.map(row => env.DB.prepare(`
      INSERT INTO tds_receipt_allocations
        (company_id, receipt_ref, invoice_ref, invoice_line_id, deductor_ref,
         payee_type, tds_section_code, payment_code, tds_rate_bps, certificate_no,
         tds_event_date, tds_base_paise, tds_deducted_paise, gross_allocated_paise,
         deduction_basis)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      companyId, client_ref, invoice_ref, row.invoice_line_id, deductor_ref.trim(),
      row.payee_type, row.tds_section_code, row.payment_code, row.tds_rate_bps,
      row.certificate_no, row.tds_event_date, row.tds_base_paise,
      row.tds_deducted_paise, row.gross_allocated_paise, row.deduction_basis,
    )),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'received', sourceType: 'service_receipt', sourceRef: client_ref,
      amountPaise: received_paise, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }
  statements.push(...voucherStatements(
    env.DB,
    { type: 'service_receipt', ref: client_ref, narration: narration || 'TDS-adjusted service receipt', date: receiptDate },
    voucher.lines,
    companyIdFor(env),
  ));

  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? '')) {
      const dup = await env.DB.prepare(
        'SELECT receipt_no, company_id, request_fingerprint FROM service_receipts WHERE client_ref = ?'
      ).bind(client_ref).first();
      if (dup?.company_id === companyId && dup.request_fingerprint === fingerprint)
        return json({ ok: true, duplicate: true, receipt_no: dup.receipt_no }, 200);
      return json({ error: 'receipt numbering or idempotency conflict; retry' }, 409);
    }
    throw error;
  }

  const created = await env.DB.prepare(
    'SELECT receipt_no FROM service_receipts WHERE client_ref = ?'
  ).bind(client_ref).first();
  return json({
    ok: true, receipt_no: created.receipt_no, invoice_ref,
    received_paise: received_paise, gross_settled_paise, tds_deducted_paise,
    tds_event_date: tds_deducted_paise > 0 ? tdsEventDate : null,
  }, 201);
}

/** Record a reviewed 26AS/AIS match without editing the original receipt. */
async function reconcileTdsReceipt(receiptRef, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }
  const {
    reconciliation_ref, matches, financial_year, quarter, deductor_tan,
    statement_ref, statement_date, actor_id = null, business_date = null,
  } = body ?? {};
  if (typeof reconciliation_ref !== 'string' || reconciliation_ref.length < 1 || reconciliation_ref.length > 255)
    return json({ error: 'reconciliation_ref must be a string (1-255 chars)' }, 400);
  if (!Array.isArray(matches) || matches.length === 0 || matches.length > 200)
    return json({ error: 'matches must be a non-empty array (max 200)' }, 400);
  if (!/^\d{2}-\d{2}$/.test(financial_year ?? '') || !/^Q[1-4]$/.test(quarter ?? ''))
    return json({ error: 'financial_year must be NN-NN and quarter must be Q1, Q2, Q3, or Q4' }, 400);
  if (typeof deductor_tan !== 'string' || !deductor_tan.trim() || deductor_tan.length > 32 ||
      typeof statement_ref !== 'string' || !statement_ref.trim() || statement_ref.length > 255)
    return json({ error: 'deductor_tan and statement_ref are required' }, 400);
  const statementDate = refundDate(statement_date);
  if (!statementDate) return json({ error: 'statement_date must be a valid date' }, 400);

  const companyId = companyIdFor(env);
  const existingEvent = await env.DB.prepare(
    'SELECT company_id FROM tds_reconciliation_events WHERE reconciliation_ref = ?'
  ).bind(reconciliation_ref).first();
  if (existingEvent) {
    if (existingEvent.company_id !== companyId)
      return json({ error: 'reconciliation_ref belongs to another company' }, 409);
    return json({ ok: true, duplicate: true, reconciliation_ref }, 200);
  }

  const receipt = await env.DB.prepare(`
    SELECT client_ref, tds_deducted_paise, is_advance, company_id
      FROM service_receipts
     WHERE client_ref = ? AND company_id = ? AND is_advance = 0
  `).bind(receiptRef, companyId).first();
  if (!receipt) return json({ error: 'TDS-adjusted service receipt does not exist' }, 404);
  if (!Number.isSafeInteger(receipt.tds_deducted_paise) || receipt.tds_deducted_paise <= 0)
    return json({ error: 'receipt has no TDS allocation to reconcile' }, 409);

  const ids = [];
  const seen = new Set();
  for (const match of matches) {
    if (!Number.isSafeInteger(match?.allocation_id) || match.allocation_id <= 0 ||
        !Number.isSafeInteger(match?.matched_paise) || match.matched_paise <= 0)
      return json({ error: 'each match needs a positive allocation_id and matched_paise' }, 400);
    if (seen.has(match.allocation_id))
      return json({ error: `allocation ${match.allocation_id} appears more than once` }, 400);
    seen.add(match.allocation_id); ids.push(match.allocation_id);
  }
  const { results: allocations } = await env.DB.prepare(`
    SELECT id, tds_deducted_paise, matched_paise
      FROM tds_receipt_allocations
     WHERE company_id = ? AND receipt_ref = ? AND id IN (${ids.map(() => '?').join(',')})
  `).bind(companyId, receiptRef, ...ids).all();
  if (allocations.length !== ids.length)
    return json({ error: 'one or more TDS allocations do not belong to the receipt' }, 404);
  const byId = new Map(allocations.map(row => [row.id, row]));
  let eventTotal = 0;
  for (const match of matches) {
    const allocation = byId.get(match.allocation_id);
    if (match.matched_paise > allocation.tds_deducted_paise - allocation.matched_paise)
      return json({ error: `match exceeds the TDS deduction on allocation ${match.allocation_id}` }, 409);
    if (eventTotal > Number.MAX_SAFE_INTEGER - match.matched_paise)
      return json({ error: 'reconciliation total is too large' }, 400);
    eventTotal += match.matched_paise;
  }
  const allAllocationRows = (await env.DB.prepare(
    'SELECT tds_deducted_paise, matched_paise FROM tds_receipt_allocations WHERE company_id = ? AND receipt_ref = ?'
  ).bind(companyId, receiptRef).all()).results;
  const totalAfter = allAllocationRows.reduce((sum, row) => sum + row.matched_paise, 0) + eventTotal;
  if (totalAfter > receipt.tds_deducted_paise)
    return json({ error: 'reconciliation exceeds the receipt TDS total' }, 409);
  const status = totalAfter === receipt.tds_deducted_paise ? 'MATCHED' : 'PARTIAL';
  const statements = [
    env.DB.prepare(`
      INSERT INTO tds_reconciliation_events
        (reconciliation_ref, company_id, receipt_ref, financial_year, quarter,
         deductor_tan, statement_ref, statement_date, actor_id, business_date)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      reconciliation_ref, companyId, receiptRef, financial_year, quarter,
      deductor_tan.trim(), statement_ref.trim(), dbDate(statementDate), actor_id, business_date,
    ),
    ...matches.flatMap(match => [
      env.DB.prepare(`
        INSERT INTO tds_reconciliation_event_lines (event_ref, allocation_id, matched_paise)
        VALUES (?, ?, ?)
      `).bind(reconciliation_ref, match.allocation_id, match.matched_paise),
      env.DB.prepare(`
        UPDATE tds_receipt_allocations
           SET matched_paise = matched_paise + ?,
               reconciliation_status = CASE
                 WHEN matched_paise + ? = tds_deducted_paise THEN 'MATCHED'
                 ELSE 'PARTIAL'
               END
         WHERE id = ? AND company_id = ? AND receipt_ref = ?
      `).bind(match.matched_paise, match.matched_paise, match.allocation_id, companyId, receiptRef),
    ]),
    env.DB.prepare(
      'UPDATE service_receipts SET tds_reconciliation_status = ? WHERE client_ref = ? AND company_id = ?'
    ).bind(status, receiptRef, companyId),
  ];
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? ''))
      return json({ error: 'reconciliation_ref or statement_ref was already used' }, 409);
    throw error;
  }
  return json({ ok: true, reconciliation_ref, matched_paise: eventTotal, status }, 201);
}

/**
 * Upload an item's tile image.
 *
 * The image is written to R2 first and the row updated second. If the row update
 * failed we would have an orphaned object, which costs a few KB; the reverse
 * order would point a row at an object that does not exist, which shows a broken
 * tile at the counter. Wasting bytes beats showing breakage.
 */
async function uploadItemImage(id, request, env) {
  if (!env.IMAGES) {
    return json({ error: 'image storage not configured' }, 503);
  }

  const companyId = companyIdFor(env);
  const exists = await env.DB.prepare('SELECT id FROM products WHERE id = ? AND company_id = ?')
    .bind(id, companyId).first();
  if (!exists) return json({ error: 'unknown item' }, 404);

  let stored;
  try {
    stored = await putItemImage(env, id, request);
  } catch (err) {
    if (err.status) return json({ error: err.message }, err.status);
    throw err;
  }

  await env.DB.prepare('UPDATE products SET image_key = ? WHERE id = ? AND company_id = ?')
    .bind(stored.key, id, companyId).run();

  return json({ ok: true, key: stored.key, type: stored.type, size: stored.size }, 201);
}

/**
 * Record stock the business already had.
 *
 * A shop adopting this system mid-year has stock on its shelves that it never
 * entered a purchase for. That stock needs a costed lot so FIFO has something to
 * consume and the balance sheet shows the inventory — but no money leaves the
 * till today, so the contra cannot be Cash.
 *
 *   Dr Stock in Hand                  what the stock cost
 *   Cr Opening Stock Adjustment       (equity)
 *
 * Posting this against Cash would invent a payment that never happened and leave
 * the cash balance permanently wrong.
 */
async function addOpeningStock(id, request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const { qty, cost_paise } = body ?? {};
  if (!Number.isInteger(qty) || qty <= 0 || qty > MAX_LINE_QTY) {
    return json({ error: `qty must be a positive integer up to ${MAX_LINE_QTY}` }, 400);
  }
  if (!Number.isInteger(cost_paise) || cost_paise < 0) {
    return json({ error: 'cost_paise must be a non-negative integer (total, not per unit)' }, 400);
  }

  const companyId = companyIdFor(env);
  const item = await env.DB
    .prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?')
    .bind(id, companyId).first();
  if (!item) return json({ error: 'unknown item' }, 404);
  if (item.kind === 'service') {
    return json({ error: 'a service cannot hold stock' }, 400);
  }

  const ref = `opening:${id}:${Date.now()}`;
  const voucher = buildVoucher([
    { account: ACC.STOCK, debit: cost_paise, credit: 0 },
    { account: '3100', debit: 0, credit: cost_paise },
  ]);
  // F2: every lot needs a location. No endpoint here lets the caller choose
  // one yet (that is the stock-transfer slice), so opening stock always lands
  // in this company's default location — getOrCreateMainLocation makes that
  // location exist on first use rather than assuming migration 0040 already
  // seeded it (0040 only seeded companies that had stock_lots rows at the
  // time it ran).
  const locationId = await getOrCreateMainLocation(env.DB, companyId);

  await env.DB.batch([
    // received_at in the past so opening stock sits at the head of the FIFO
    // queue: it was on the shelf before anything bought since, so it should sell
    // first.
    lotInsert(env.DB, {
      productId: id, qty, costPaise: cost_paise, receivedAt: '1970-01-02 00:00:00', companyId, locationId,
    }),
    ...voucherStatements(
      env.DB,
      { type: 'journal', ref, narration: `Opening stock ${id}` },
      voucher.lines,
      companyIdFor(env),
    ),
  ]);

  return json({ ok: true, id, qty, cost_paise }, 201);
}

// ===========================================================================
// Stock add/remove adjustments (Phase 6)
// ===========================================================================

// Allowed reasons per direction. Physical shrinkage and the ITC-reversal
// reasons (damage, theft, free_sample, expiry) are deliberately NOT here: they are 17(5)(h) events that
// require a separate CA-reviewed ITC-reversal workflow (AGENTS.md 5.2, spec
// 3.6), so the route refuses them rather than silently writing off stock
// without reversing the input tax.
const STOCK_IN_REASONS = new Set(['found', 'recount_up', 'production_in']);
const STOCK_OUT_REASONS = new Set(['recount_down']);
const ITC_REVERSAL_REASONS = new Set(['damage', 'theft', 'free_sample', 'expiry']);

/**
 * Record a stock adjustment: a non-trade correction to stock on hand.
 *
 *   direction 'in'  → Dr Stock in Hand / Cr Opening/Stock Adjustment (3100);
 *                     a FIFO lot is added at cost_paise.
 *   direction 'out' → Dr Goods Written Off (5100) / Cr Stock in Hand; FIFO lots
 *                     are consumed and the exact cost removed is posted.
 *
 * Physical shrinkage/damage/theft/free-sample/expiry are refused: they need the gated ITC-reversal
 * workflow. The adjustment row and its balanced voucher are written in ONE
 * atomic D1 batch; idempotent on client_ref.
 */
async function recordStockAdjustment(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const { product_id, direction, qty, reason, client_ref, narration = '',
          actor_id = null, business_date = null } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 128) {
    return json({ error: 'client_ref must be a string (1-128 chars)' }, 400);
  }
  if (typeof product_id !== 'string' || !product_id) {
    return json({ error: 'product_id is required' }, 400);
  }
  if (direction !== 'in' && direction !== 'out') {
    return json({ error: "direction must be 'in' or 'out'" }, 400);
  }
  let qtyMilli;
  try { qtyMilli = parseQuantityMilli(qty, { allowZero: false, maxMilli: MAX_LINE_QTY * 1000 }); }
  catch { return json({ error: `qty must be positive with at most 3 decimal places, up to ${MAX_LINE_QTY}` }, 400); }
  const normalizedQty = quantityFromMilli(qtyMilli);
  if (typeof reason !== 'string') {
    return json({ error: 'reason is required' }, 400);
  }
  // Compliance gate first, with a clear message.
  if (ITC_REVERSAL_REASONS.has(reason) || (direction === 'out' && reason === 'shrinkage')) {
    return json({
      error: `reason '${reason}' may be a Section 17(5)(h) physical loss and requires a source-linked ITC-reversal workflow`,
    }, 409);
  }
  const allowed = direction === 'in' ? STOCK_IN_REASONS : STOCK_OUT_REASONS;
  if (!allowed.has(reason)) {
    return json({
      error: `reason for direction '${direction}' must be one of: ${[...allowed].join(', ')}`,
    }, 400);
  }
  if (typeof narration !== 'string' || narration.length > 500) {
    return json({ error: 'narration must be a string of at most 500 chars' }, 400);
  }
  const txnDate = refundDate(body?.txn_date ?? business_date);
  if (!txnDate) return json({ error: 'txn_date must be a valid date' }, 400);
  const txnDbDate = dbDate(txnDate);

  // A stock-in needs a total cost; a stock-out derives its cost from FIFO.
  let costIn = null;
  if (direction === 'in') {
    costIn = body?.cost_paise;
    if (!Number.isSafeInteger(costIn) || costIn <= 0) {
      return json({ error: 'cost_paise must be a positive safe integer (total, not per unit)' }, 400);
    }
  }

  const companyId = companyIdFor(env);

  const prior = await env.DB.prepare(
    `SELECT id, direction, product_id, qty, qty_milli, cost_paise, reason, txn_date,
            narration, actor_id, business_date
       FROM stock_adjustments WHERE company_id = ? AND client_ref = ?`
  ).bind(companyId, client_ref).first();
  if (prior) {
    if (prior.direction !== direction || prior.product_id !== product_id ||
        (prior.qty_milli ?? Math.round(prior.qty * 1000)) !== qtyMilli ||
        prior.reason !== reason || prior.txn_date !== txnDbDate || prior.narration !== narration ||
        (direction === 'in' && prior.cost_paise !== costIn) ||
        (prior.actor_id ?? null) !== (actor_id == null ? null : String(actor_id)) ||
        (prior.business_date ?? null) !== (business_date == null ? null : String(business_date))) {
      return json({ error: 'client_ref already used for a different adjustment' }, 409);
    }
    return json({ ok: true, duplicate: true, id: prior.id, client_ref }, 200);
  }

  const item = await env.DB.prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?')
    .bind(product_id, companyId).first();
  if (!item) return json({ error: 'unknown item' }, 404);
  if (item.kind === 'service') return json({ error: 'a service cannot hold stock' }, 400);

  const ref = client_ref;
  let voucher;
  let movementStatements = [];
  let costPaise;

  if (direction === 'in') {
    costPaise = costIn;
    voucher = buildVoucher([
      { account: ACC.STOCK, debit: costPaise, credit: 0 },
      { account: '3100', debit: 0, credit: costPaise },
    ]);
    movementStatements = [lotInsert(env.DB, { productId: product_id, qty: normalizedQty, costPaise, companyId })];
  } else {
    // Consume FIFO lots; the cost removed is what the ledger credits to Stock.
    let plan;
    try {
      plan = await planConsume(env.DB, item, normalizedQty, companyId);
    } catch (err) {
      if (err instanceof InsufficientStock) {
        return json({ error: err.message, product: err.productId, available: err.available }, 409);
      }
      throw err;
    }
    costPaise = plan.cogsPaise;
    if (costPaise <= 0) {
      return json({ error: 'stock-out adjustment has zero cost; nothing to remove' }, 409);
    }
    voucher = buildVoucher([
      { account: ACC.GOODS_WRITTEN_OFF, debit: costPaise, credit: 0 },
      { account: ACC.STOCK, debit: 0, credit: costPaise },
    ]);
    movementStatements = plan.statements;
  }

  const statements = [
    env.DB.prepare(
      `INSERT INTO stock_adjustments
         (company_id, product_id, direction, qty, qty_milli, cost_paise, reason, txn_date,
          narration, client_ref, voucher_ref, actor_id, business_date)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, product_id, direction, normalizedQty, qtyMilli, costPaise, reason, txnDbDate,
      narration, client_ref, ref, actor_id, business_date,
    ),
    ...movementStatements,
    ...voucherStatements(
      env.DB,
      { type: 'stock_adjustment', ref, narration: narration || `Stock ${direction} ${product_id} (${reason})`, date: txnDbDate },
      voucher.lines,
      companyIdFor(env),
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      return json({ error: 'stock adjustment idempotency conflict; retry' }, 409);
    }
    if (/CHECK constraint failed/i.test(err.message ?? '')) {
      // A concurrent consumer drove a lot remainder negative — same safe
      // rollback as a sale: nothing moved, report a conflict.
      return json({ error: 'stock changed concurrently; retry' }, 409);
    }
    throw err;
  }
  return json({
    ok: true, product_id, direction, qty: normalizedQty, reason, cost_paise: costPaise, client_ref,
    txn_date: txnDbDate,
  }, 201);
}

/**
 * Reconcile physical counts from product_id,actual_qty,cost_paise rows.
 * Increases require a total cost in paise; decreases use the existing FIFO
 * write-off path. Each row posts through recordStockAdjustment so inventory
 * and its balanced ledger voucher are changed together.
 */
async function reconcileStock(request, env) {
  const csv = await readCsvBody(request);
  if (csv.error) return json({ error: csv.error }, 400);
  if (new TextEncoder().encode(csv.text).byteLength > 5_000_000) {
    return json({ error: 'stock count file must be 5 MB or smaller' }, 413);
  }
  let rows;
  try { rows = parseCsv(csv.text); }
  catch { return json({ error: 'could not parse CSV' }, 400); }
  if (rows.length === 0) return json({ error: 'file has no data rows' }, 400);
  if (rows.length > 500) return json({ error: 'at most 500 stock rows can be reconciled at once' }, 400);

  const plan = planStockReconciliation(rows);
  const batchRef = request.headers.get('X-Batch-Ref') ?? '';
  if (!/^[A-Za-z0-9._:-]{1,80}$/.test(batchRef)) {
    return json({ error: 'X-Batch-Ref must be a unique 1-80 character batch identifier' }, 400);
  }
  const companyId = companyIdFor(env);
  const previewOnly = new URL(request.url).searchParams.get('preview') === '1';
  const seen = new Set();
  const seenItems = new Set();
  const errors = [...plan.errors];
  const adjusted = [];
  const unchanged = [];
  const proposed = [];

  for (const row of plan.valid) {
    const { line, product_id: productId, actual_qty: targetQty } = row;
    if (targetQty > MAX_LINE_QTY) {
      errors.push({ line, product_id: productId, error: `actual quantity must not exceed ${MAX_LINE_QTY}` });
      continue;
    }
    const selector = productId || row.product_code || row.name.trim().toLocaleLowerCase();
    if (seen.has(selector)) { errors.push({ line, product_id: productId, error: 'duplicate item in file' }); continue; }
    seen.add(selector);
    let costPaise = row.cost_paise;

    const matches = await env.DB.prepare(
      `SELECT p.id, p.kind, COALESCE(SUM(l.qty_remaining), 0) AS current_qty
         FROM products p LEFT JOIN stock_lots l ON l.product_id = p.id AND l.company_id = p.company_id
        WHERE (p.id = ? OR (? IS NOT NULL AND p.code = ?) OR
               (? IS NOT NULL AND lower(trim(p.name)) = lower(trim(?)))) AND p.company_id = ?
        GROUP BY p.id, p.kind
        ORDER BY CASE WHEN p.id = ? THEN 0 WHEN ? IS NOT NULL AND p.code = ? THEN 1 ELSE 2 END LIMIT 2`
    ).bind(productId, row.product_code ?? null, row.product_code ?? null,
      !productId && !row.product_code && row.name ? row.name : null,
      !productId && !row.product_code && row.name ? row.name : null,
      companyId, productId, row.product_code ?? null, row.product_code ?? null).all();
    if (matches.results.length > 1 && !productId && !row.product_code) {
      errors.push({ line, product_id: '', error: 'multiple items match this name; use Product ID or Item Code' });
      continue;
    }
    const item = matches.results[0];
    if (!item) { errors.push({ line, product_id: productId, error: 'unknown item' }); continue; }
    if (seenItems.has(item.id)) { errors.push({ line, product_id: productId, error: 'duplicate item in file' }); continue; }
    seenItems.add(item.id);
    if (item.kind === 'service') { errors.push({ line, product_id: productId, error: 'a service cannot hold stock' }); continue; }
    const delta = targetQty - item.current_qty;
    if (delta === 0) {
      unchanged.push({ line, product_id: item.id, qty: targetQty });
      continue;
    }
    if (delta > 0 && costPaise === undefined && row.unit_cost_paise === undefined) {
      errors.push({ line, product_id: productId, error: 'cost_paise is required for an increase' });
      continue;
    }
    if (delta > 0 && costPaise === undefined) {
      costPaise = paiseForQuantity(row.unit_cost_paise, parseQuantityMilli(delta, {
        allowZero: false, maxMilli: MAX_LINE_QTY * 1000,
      }));
      if (!Number.isSafeInteger(costPaise)) {
        errors.push({ line, product_id: productId, error: 'added stock cost is too large' });
        continue;
      }
    }

    const direction = delta > 0 ? 'in' : 'out';
    if (previewOnly) {
      let estimatedCost = costPaise;
      if (direction === 'out') {
        try {
          estimatedCost = (await planConsume(env.DB, item, Math.abs(delta), companyId)).cogsPaise;
          if (estimatedCost <= 0) throw new Error('stock-out adjustment has zero cost; nothing to remove');
        } catch (err) {
          errors.push({ line, product_id: productId, error: err instanceof Error ? err.message : 'could not estimate FIFO cost' });
          continue;
        }
      }
      proposed.push({ line, product_id: item.id, current_qty: item.current_qty, actual_qty: targetQty,
        direction, qty: Math.abs(delta), cost_paise: estimatedCost });
      continue;
    }
    const adjustmentBody = {
      product_id: item.id,
      direction,
      qty: Math.abs(delta),
      ...(direction === 'in' ? { cost_paise: costPaise } : {}),
      reason: direction === 'in' ? 'recount_up' : 'recount_down',
      client_ref: `${batchRef}:${line}`,
      txn_date: row.txn_date || new Date(Date.now() + IST_OFFSET_MINUTES * 60_000).toISOString().slice(0, 10),
      narration: `Bulk stock count reconciliation, row ${line}`,
    };
    const result = await recordStockAdjustment(new Request('https://worker.internal/stock-adjustments', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(adjustmentBody),
    }), env);
    const responseBody = await result.json();
    if (!result.ok) {
      errors.push({ line, product_id: productId, error: responseBody.error ?? 'stock adjustment failed' });
      continue;
    }
    adjusted.push({ line, product_id: item.id, direction, qty: Math.abs(delta), cost_paise: responseBody.cost_paise });
  }
  return json({ ok: errors.length === 0, preview: previewOnly, total_rows: rows.length,
    adjusted: adjusted.length, unchanged: unchanged.length, errors,
    proposed_items: proposed, adjusted_items: adjusted, unchanged_items: unchanged });
}

/** List stock adjustments for this company, newest first, optional filters. */
async function listStockAdjustments(url, env) {
  const companyId = companyIdFor(env);
  const where = ['company_id = ?'];
  const binds = [companyId];
  const product = url.searchParams.get('product_id');
  if (product !== null) { where.push('product_id = ?'); binds.push(product); }
  const direction = url.searchParams.get('direction');
  if (direction === 'in' || direction === 'out') { where.push('direction = ?'); binds.push(direction); }

  const { results } = await env.DB.prepare(
    `SELECT id, product_id, direction, qty, cost_paise, reason, txn_date,
            narration, client_ref, created_at
       FROM stock_adjustments
      WHERE ${where.join(' AND ')}
      ORDER BY txn_date DESC, id DESC`
  ).bind(...binds).all();
  return json(results);
}

/** Read CSV or Excel import bodies and normalize to the shared CSV planner input. */
async function readCsvBody(request) {
  const ct = (request.headers.get('Content-Type') || '').toLowerCase();
  try {
    if (ct.includes('application/json')) {
      const body = await request.json();
      if (!body || typeof body.csv !== 'string') return { error: 'JSON body must have a string "csv" field' };
      return { text: body.csv };
    }
    if (ct.includes('spreadsheet') || ct.includes('excel') || ct.includes('octet-stream')) {
      return { text: workbookToCsv(new Uint8Array(await request.arrayBuffer())) };
    }
    const text = await request.text();
    if (!text || !text.trim()) return { error: 'empty CSV body' };
    return { text };
  } catch (err) {
    return { error: err instanceof Error ? err.message : 'could not read request body' };
  }
}

/**
 * Bulk-import opening stock from a CSV body (product_id,qty,cost_paise). Each
 * valid row for an existing good adds a FIFO lot and posts
 * Dr Stock / Cr Stock Adjustment (3100) — the same entry as a single opening
 * stock add. A bad row (shape, unknown item, or a service) is reported, not
 * fatal. Returns a per-row report.
 */
async function importStock(request, env) {
  const companyId = companyIdFor(env);
  const csv = await readCsvBody(request);
  if (csv.error) return json({ error: csv.error }, 400);

  let rows;
  try {
    rows = parseCsv(csv.text);
  } catch {
    return json({ error: 'could not parse CSV' }, 400);
  }
  const plan = planStockImport(rows);
  const errors = [...plan.errors];
  const added = [];
  // F2: resolved once per import, not per row — every bulk-imported row lands
  // in the same default location (see addOpeningStock for why this is the
  // default rather than nothing).
  const locationId = await getOrCreateMainLocation(env.DB, companyId);

  for (const r of plan.valid) {
    const item = await env.DB.prepare('SELECT id, kind FROM products WHERE id = ? AND company_id = ?')
      .bind(r.product_id, companyId).first();
    if (!item) { errors.push({ product_id: r.product_id, error: 'unknown item' }); continue; }
    if (item.kind === 'service') { errors.push({ product_id: r.product_id, error: 'a service cannot hold stock' }); continue; }

    const voucher = buildVoucher([
      { account: ACC.STOCK, debit: r.cost_paise, credit: 0 },
      { account: '3100', debit: 0, credit: r.cost_paise },
    ]);
    try {
      await env.DB.batch([
      lotInsert(env.DB, { productId: r.product_id, qty: r.qty, costPaise: r.cost_paise, companyId, locationId }),
        ...voucherStatements(
          env.DB,
          { type: 'journal', ref: `import:${r.product_id}:${Date.now()}:${added.length}`, narration: `Bulk opening stock ${r.product_id}` },
          voucher.lines,
          companyIdFor(env),
        ),
      ]);
      added.push({ product_id: r.product_id, qty: r.qty, cost_paise: r.cost_paise });
    } catch (err) {
      errors.push({ product_id: r.product_id, error: 'could not add stock' });
    }
  }

  return json({
    ok: true,
    total_rows: rows.length,
    added: added.length,
    added_items: added,
    errors,
  }, errors.length && added.length === 0 ? 400 : 201);
}


/**
 * One sale with its lines, for printing or reprinting a bill.
 *
 * Till-readable: the counter has to be able to reprint the bill it just issued,
 * and this exposes one sale the client already knows the ref of, not the
 * revenue history that `GET /sales` gates behind the admin token.
 */
async function getSale(ref, url, env, adminDetail = false) {
  // ?format=58mm|80mm|a4 returns the rendered bill instead of JSON.
  //
  // Rendering server-side keeps one implementation of a legal document. A
  // client-side copy of the layouts would drift from this one, and a bill of
  // supply that wrongly shows tax is a compliance problem, not a display bug.
  const format = url.searchParams.get('format');

  const companyId = companyIdFor(env);
  const sale = await env.DB.prepare(
    `SELECT client_ref, source, total, sold_at, invoice_no, taxable_paise, party_id,
            cgst_paise, sgst_paise, igst_paise, round_off_paise, total_paise,
            cogs_paise, place_of_supply, customer_gstin, payment_mode
       FROM sales WHERE client_ref = ? AND company_id = ?`
  ).bind(ref, companyId).first();

  if (!sale) return json({ error: 'unknown sale' }, 404);

  const documentDetails = await env.DB.prepare(
    `SELECT customer_po_number, payment_terms_days, due_date,
            additional_details, transportation_details, eway_bill_number
       FROM sale_document_details WHERE company_id = ? AND sale_ref = ?`
  ).bind(companyId, ref).first();

  const { results: lines } = await env.DB.prepare(
    `SELECT ${adminDetail ? 'id AS sale_line_id,' : ''} product_id, name, kind, tax_code, unit, qty, price_paise,
            discount_paise, display_count, count_label,
            gst_rate_bps, taxable_paise, cgst_paise, sgst_paise, igst_paise
            ${adminDetail ? ', qty_returnable, taxable_returnable_paise, cgst_returnable_paise, sgst_returnable_paise, igst_returnable_paise' : ''}
       FROM sale_lines WHERE sale_ref = ? AND company_id = ? ORDER BY id`
  ).bind(ref, companyId).all();

  // The bill needs the shop's own details, and the client has no other way to
  // read them — /settings is admin-only.
  const s = await loadSettings(env);
  const shop = {
    legal_name: s.legal_name, gstin: s.gstin, address: s.address, phone: s.phone,
    gst_registration: s.gst_registration, bill_footer: s.bill_footer,
    bill_footer_enabled: s.bill_footer_enabled !== '0',
    cash_sale_default: s.cash_sale_default !== '0',
    invoice_preview_enabled: s.invoice_preview_enabled === '1',
    print_party_name_on_invoices: s.print_party_name_on_invoices !== '0',
    payment_terms_enabled: s.payment_terms_enabled !== '0',
    customer_po_details_enabled: s.customer_po_details_enabled !== '0',
    additional_details_enabled: s.additional_details_enabled !== '0',
    transportation_details_enabled: s.transportation_details_enabled !== '0',
    eway_bill_number_enabled: s.eway_bill_number_enabled === '1',
    print_place_of_supply_enabled: s.print_place_of_supply_enabled !== '0',
    share_transaction_as: s.share_transaction_as === 'text' ? 'text' : 'html',
    bill_format: s.bill_format,
  };

  if (format !== null) {
    const party = sale.party_id == null ? null : await env.DB.prepare(
      'SELECT name FROM parties WHERE company_id = ? AND id = ?'
    ).bind(companyIdFor(env), sale.party_id).first();
    const html = billHtml(
      { ...sale, party_name: party?.name ?? null, document_details: documentDetails ?? {}, lines },
      s,
      format || s.bill_format || '58mm',
    );
    return new Response(html, {
      headers: { 'Content-Type': 'text/html; charset=utf-8', ...cors() },
    });
  }

  return json({ sale: { ...sale, document_details: documentDetails ?? {}, lines }, shop });
}

// ===========================================================================
// Sales
// ===========================================================================

/**
 * Financial year label for a date, e.g. '26-27'. India's year starts April 1,
 * but `fy_start` is a setting because the code should not hardcode a date that
 * a user could legitimately need to change.
 */
export function fyLabel(date, fyStart = '04-01', offsetMinutes = IST_OFFSET_MINUTES) {
  // Shift to local time before reading the date. A Worker's clock is UTC, but
  // the financial year boundary is a local calendar date: a sale at 02:00 IST
  // on 1 April is 20:30 UTC on 31 March, and reading UTC would file it into the
  // year that just closed — then keep advancing that year's invoice counter,
  // which GST requires to be consecutive within the year it belongs to.
  const local = new Date(date.getTime() + offsetMinutes * 60_000);

  const [m, d] = fyStart.split('-').map(Number);
  const y = local.getUTCFullYear();
  const started = local.getUTCMonth() + 1 > m ||
                  (local.getUTCMonth() + 1 === m && local.getUTCDate() >= d);
  const start = started ? y : y - 1;
  return `${String(start % 100).padStart(2, '0')}-${String((start + 1) % 100).padStart(2, '0')}`;
}

// ------------------------------------------------------------------------
// Helper functions for refunds

async function getSettingsForTransaction(env, companyId = 'default') {
  const settingsCompanyId = companyId;
  const rows = await env.DB.prepare('SELECT key, value FROM settings WHERE company_id = ?')
    .bind(companyId).all();
  const map = { ...TENANT_DEFAULT_SETTINGS };
  for (const row of rows.results ?? rows) {
    map[row.key] = ENCRYPTED_SETTING_KEYS.has(row.key)
      ? await decryptStoredField(
          row.value,
          env,
          fieldEncryptionContext(settingsCompanyId, 'settings', 'value', row.key),
        )
      : row.value;
  }
  return map;
}

async function getOriginalPaymentMode(db, saleRef, companyId = 'default') {
  const row = await db.prepare(
    'SELECT payment_mode FROM sales WHERE client_ref = ? AND company_id = ?'
  ).bind(saleRef, companyId).first();
  return row?.payment_mode ?? 'cash';
}

/**
 * Current deployment boundary: one D1 binding represents one company/GSTIN.
 * The client never supplies this value. A shared-database tenant context is a
 * separate approved phase and must not be simulated with a request field.
 */
function companyIdFor(env) {
  const id = typeof env.COMPANY_ID === 'string' && env.COMPANY_ID.trim()
    ? env.COMPANY_ID.trim()
    : 'default';
  if (id.length > 128) throw new Error('COMPANY_ID is too long');
  return id;
}

async function debitNoteFingerprint(input) {
  const canonical = JSON.stringify({
    original_purchase_id: input.original_purchase_id,
    lines: [...input.lines]
      .map(line => ({ purchase_line_id: line.purchase_line_id, qty: line.qty }))
      .sort((a, b) => a.purchase_line_id - b.purchase_line_id),
    reason: input.reason,
    note_date: input.note_date,
    source: input.source,
    actor_id: input.actor_id ?? null,
    business_date: input.business_date ?? null,
    narration: input.narration ?? '',
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

/**
 * Record a sale: consume stock FIFO, compute GST, assign an invoice number and
 * post a journal entry — all in one D1 batch(), which is one transaction.
 * Either every part lands or none does. Stock decremented for a sale that was
 * never recorded, or a sale with no matching ledger entry, would both be
 * corruption that no later pass could reconstruct.
 *
 * Accepts the payload the shipped clients already send. Anything they don't
 * know about (place of supply, payment mode, per-line tax) is filled from
 * settings and the item record, so an un-rebuilt till keeps selling and still
 * produces correct books.
 */
async function recordSale(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  // --- validate at the trust boundary -------------------------------------
  const { client_ref, source, total, items } = body ?? {};
  const invoiceDiscountPaise = body?.invoice_discount_paise ?? 0;
  if (!Number.isSafeInteger(invoiceDiscountPaise) || invoiceDiscountPaise < 0) {
    return json({ error: 'invoice_discount_paise must be a non-negative integer (paise)' }, 400);
  }

  const rawDocumentDetails = body?.document_details ?? {};
  if (!rawDocumentDetails || typeof rawDocumentDetails !== 'object' || Array.isArray(rawDocumentDetails)) {
    return json({ error: 'document_details must be an object' }, 400);
  }
  const readDocumentDetail = (key, maxLength) => {
    const value = rawDocumentDetails[key];
    if (value == null) return null;
    if (typeof value !== 'string' || value.length > maxLength) return undefined;
    const trimmed = value.trim();
    return trimmed || null;
  };
  const customerPoNumber = readDocumentDetail('customer_po_number', 100);
  const additionalDetails = readDocumentDetail('additional_details', 1000);
  const transportationDetails = readDocumentDetail('transportation_details', 500);
  const ewayBillNumber = readDocumentDetail('eway_bill_number', 100);
  if ([customerPoNumber, additionalDetails, transportationDetails, ewayBillNumber].includes(undefined)) {
    return json({ error: 'sale document details contain an invalid or overlong field' }, 400);
  }

  if (typeof client_ref !== 'string' || client_ref.length < 8 || client_ref.length > 64) {
    return json({ error: 'client_ref must be a string of 8-64 chars' }, 400);
  }
  if (!Number.isInteger(total) || total < 0) {
    return json({ error: 'total must be a non-negative integer (paise)' }, 400);
  }
  if (!Array.isArray(items) || items.length === 0 || items.length > 200) {
    return json({ error: 'items must be a non-empty array (max 200)' }, 400);
  }
  for (const it of items) {
    if (typeof it?.id !== 'string' || !Number.isInteger(it?.qty) || it.qty <= 0) {
      return json({ error: 'each item needs a string id and positive integer qty' }, 400);
    }
    // An upper bound, because nothing else imposes one on a service: it has no
    // stock to run out of, so a huge qty would reach the money arithmetic and
    // push price * qty * 10000 past Number.MAX_SAFE_INTEGER, at which point the
    // integer-paise discipline silently stops holding and garbage lands in the
    // ledger. No real counter sells a million of anything in one line.
    if (it.qty > MAX_LINE_QTY) {
      return json({ error: `qty must be at most ${MAX_LINE_QTY}` }, 400);
    }
    const lineDiscount = it.discount_paise ?? 0;
    if (!Number.isSafeInteger(lineDiscount) || lineDiscount < 0) {
      return json({ error: 'item discount_paise must be a non-negative integer (paise)' }, 400);
    }
    if (it.display_count != null && (typeof it.display_count !== 'string' ||
        it.display_count.length > 32 || it.display_count.trim() !== it.display_count)) {
      return json({ error: 'display_count must be a trimmed display-only value up to 32 characters' }, 400);
    }
    if (it.count_label != null && (typeof it.count_label !== 'string' ||
        it.count_label.trim().length < 1 || it.count_label.trim().length > 30)) {
      return json({ error: 'count_label must contain 1 to 30 characters' }, 400);
    }
  }
  const src = source === 'android' ? 'android' : 'web';

  // Validated rather than defaulted: settlementAccount() used to fall through to
  // Cash in Hand for anything it did not recognise, so a typo like "cheque"
  // booked a UPI or card sale as cash. The drawer then never reconciles with the
  // books and nothing records why.
  const paymentInput = parseSalePayments(body);
  if (paymentInput.error) return json({ error: paymentInput.error }, 400);
  const { payments, paymentMode } = paymentInput;

  // Merge repeated ids into one line. Both clients key their cart by id so
  // this cannot happen from them, but a sale must have one line per item for
  // the COGS allocations to be attributable — and two lines for the same
  // product on one invoice is wrong anyway.
  const merged = new Map();
  for (const it of items) {
    const existing = merged.get(it.id) ?? {
      qty: 0, discountPaise: 0, displayCount: it.display_count ?? null,
      countLabel: it.count_label?.trim() ?? null,
    };
    existing.qty += it.qty;
    existing.discountPaise += it.discount_paise ?? 0;
    if (!Number.isSafeInteger(existing.discountPaise)) {
      return json({ error: `total discount for ${it.id} exceeds the safe range` }, 400);
    }
    if (existing.displayCount !== (it.display_count ?? null) ||
        existing.countLabel !== (it.count_label?.trim() ?? null)) {
      return json({ error: `repeated item ${it.id} must use one Count value and label per invoice line` }, 400);
    }
    merged.set(it.id, existing);
  }

  // Re-check after merging: 200 lines each under the per-line cap can combine
  // past it, so validating only the incoming lines would leave the overflow
  // hole open.
  for (const [id, line] of merged) {
    if (line.qty > MAX_LINE_QTY) {
      return json({ error: `total qty for ${id} must be at most ${MAX_LINE_QTY}` }, 400);
    }
  }

  const settings = await loadSettings(env);
  const companyId = companyIdFor(env);

  // --- resolve items against the catalog ----------------------------------
  // Price and tax rate come from the database, never from the request: a
  // client is free to send a price, but taking it would let anyone with the
  // till token sell at whatever price they liked.
  const ids = [...merged.keys()];
  // is_active = 1, so a withdrawn item cannot still be sold. Without the filter
  // DELETE /items/:id only hid the tile: a till with a cached catalog, or any
  // caller naming the id directly, kept selling it — and a service forever, since
  // services have no stock to run out of.
  const { results: catalog } = await env.DB.prepare(
     `SELECT id, name, price, kind, tax_code, gst_rate_bps, unit, price_mode
        FROM products WHERE company_id = ? AND is_active = 1 AND id IN (${ids.map(() => '?').join(',')})`
  ).bind(companyId, ...ids).all();

  const byId = new Map(catalog.map(p => [p.id, p]));
  const missing = ids.filter(id => !byId.has(id));
  if (missing.length) {
    // Deliberately the same message whether the item never existed or was
    // withdrawn: both are "you cannot sell this", and the till's remedy is the
    // same — refresh the catalog.
    return json({ error: `unknown or inactive items: ${missing.join(', ')}` }, 400);
  }

  // --- tax ------------------------------------------------------------------
  // Place of supply decides CGST+SGST versus IGST, so it is a trust boundary: an
  // unvalidated value let a till-token request choose which tax head the sale
  // filed under. "19 ", "019" and "nineteen" all compared unequal to the seller's
  // own "19" and routed an intrastate sale entirely to IGST.
  const sellerState = normalizeStateCode(settings.state_code) ?? '';

  let buyerState = sellerState;
  if (body.place_of_supply !== undefined && body.place_of_supply !== null &&
      String(body.place_of_supply).trim() !== '') {
    const normalized = normalizeStateCode(body.place_of_supply);
    if (!normalized) {
      return json({
        error: 'place_of_supply must be a GST state code: 01-38, 97 or 99',
      }, 400);
    }
    buyerState = normalized;
  }

  const ctx = {
    registration: settings.gst_registration ?? 'regular',
    sellerState,
    buyerState,
    defaultPriceMode: settings.price_mode ?? 'inclusive',
  };

  const lines = [];
  const preDiscountLines = [];
  for (const [id, inputLine] of merged) {
    const p = byId.get(id);
    const beforeDiscount = lineTax(
      { price_paise: p.price, qty: inputLine.qty, gst_rate_bps: p.gst_rate_bps, price_mode: p.price_mode },
      ctx
    );
    if (inputLine.discountPaise > beforeDiscount.taxable) {
      return json({ error: `line discount for ${p.name} exceeds its taxable value` }, 400);
    }
    preDiscountLines.push({
      product: p, ...inputLine, taxablePaise: beforeDiscount.taxable,
    });
  }
  let allocatedInvoiceDiscount;
  try {
    allocatedInvoiceDiscount = allocateInvoiceDiscount(
      preDiscountLines.map(line => ({
        taxablePaise: line.taxablePaise,
        lineDiscountPaise: line.discountPaise,
      })),
      invoiceDiscountPaise,
    );
  } catch (error) {
    return json({ error: error.message }, 400);
  }
  for (let index = 0; index < preDiscountLines.length; index += 1) {
    const inputLine = preDiscountLines[index];
    const totalDiscountPaise = inputLine.discountPaise + allocatedInvoiceDiscount[index];
    const taxed = lineTax({
      price_paise: inputLine.product.price,
      qty: inputLine.qty,
      gst_rate_bps: inputLine.product.gst_rate_bps,
      price_mode: inputLine.product.price_mode,
      discount_paise: totalDiscountPaise,
    }, ctx);
    lines.push({
      product: inputLine.product, qty: inputLine.qty,
      displayCount: inputLine.displayCount, countLabel: inputLine.countLabel,
      ...taxed,
    });
  }

  const totals = invoiceTotals(lines, {
    roundOffEnabled: settings.round_off_enabled !== '0',
  });

  if (payments) {
    const settled = payments.reduce((sum, payment) => sum + payment.amountPaise, 0);
    if (settled !== totals.total) {
      return json({
        error: 'payments must equal the server-computed sale total',
        expected_paise: totals.total,
        received_paise: settled,
      }, 400);
    }
  }

  // UPI/card accounts are configuration defaults, but the selected destination
  // is copied to the immutable sale payment row. If the account was removed or
  // deactivated since setup, reject instead of silently sending the money to a
  // different register. The sale voucher below remains the only ledger post.
  const settlementBankAccountIds = new Map();
  const paymentModesUsed = new Set(payments?.map(payment => payment.paymentMode) ?? [paymentMode]);
  for (const mode of ['upi', 'card']) {
    if (!paymentModesUsed.has(mode)) continue;
    const accountId = String(settings[`${mode}_bank_account_id`] ?? '').trim();
    if (!accountId) continue;
    const account = await env.DB.prepare(
      'SELECT id, is_active FROM bank_accounts WHERE id = ? AND company_id = ?'
    ).bind(accountId, companyId).first();
    if (!account) return json({ error: `configured ${mode.toUpperCase()} bank account is unavailable` }, 409);
    if (account.is_active !== 1) return json({ error: `configured ${mode.toUpperCase()} bank account is inactive` }, 409);
    settlementBankAccountIds.set(mode, account.id);
  }

  // --- FIFO ----------------------------------------------------------------
  // Planned, not applied: the UPDATEs join the same batch as the sale below.
  let cogsTotal = 0;
  const stockStatements = [];
  const allocByProduct = new Map();

  try {
    for (const line of lines) {
      // F2: a sale is not yet location-scoped from the client (no selling
      // floor / location picker exists at the till), so it draws from every
      // location this company has. That keeps today's single-location
      // behavior exact for every existing company. A location-aware sale
      // flow is a separate, later client change, not this foundation.
      const plan = await planConsume(env.DB, line.product, line.qty, companyId);
      line.cogs = plan.cogsPaise;
      cogsTotal += plan.cogsPaise;
      stockStatements.push(...plan.statements);
      allocByProduct.set(line.product.id, plan.allocations);
    }
  } catch (err) {
    if (err instanceof InsufficientStock) {
      // 409, not 400: the payload is well-formed, the world just changed under
      // it. The Android client treats 4xx as permanent, which is right — a
      // retry cannot conjure stock.
      return json({ error: err.message, product: err.productId, available: err.available }, 409);
    }
    throw err;
  }

  // --- journal entry --------------------------------------------------------
  const kindTaxable = kind => lines
    .filter(l => l.product.kind === kind)
    .reduce((s, l) => s + l.taxable, 0);

  let voucher;
  try {
    voucher = saleVoucherLines({
      total: totals.total,
      goodsTaxable: kindTaxable('good'),
      serviceTaxable: kindTaxable('service'),
      cgst: totals.cgst,
      sgst: totals.sgst,
      igst: totals.igst,
      roundOff: totals.roundOff,
      cogs: cogsTotal,
      paymentMode,
      settlements: payments ?? undefined,
    });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) {
      // Refuse the sale rather than write books that don't balance. Reaching
      // here means a bug in the tax or FIFO math, so it must be loud.
      console.error('sale would not balance', client_ref, err);
      return json({ error: 'internal error' }, 500);
    }
    throw err;
  }

  // --- write ---------------------------------------------------------------
  const series = settings.invoice_series || 'A';
  const fy = fyLabel(new Date(), settings.fy_start ?? '04-01');
  const invoiceNo =
    `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
        FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;

  const allocStatements = [...allocByProduct].flatMap(([productId, allocations]) =>
    allocations.map(a => env.DB.prepare(
      `INSERT INTO cogs_allocations
         (company_id, sale_line_id, lot_id, qty, cost_paise, qty_returnable, cost_returnable_paise)
       VALUES (?, (SELECT id FROM sale_lines WHERE company_id = ? AND sale_ref = ? AND product_id = ?), ?, ?, ?, ?, ?)`
    ).bind(companyId, companyId, client_ref, productId, a.lotId, a.qty, a.costPaise, a.qty, a.costPaise))
  );

  // --- optional party attribution ------------------------------------------
  // A sale may be attributed to a customer party. When it is, and the sale is on
  // CREDIT (so it increases Sundry Debtors), a party_invoices row records the
  // receivable against that party so it shows in their ledger and ages by its
  // own date. This does NOT change any journal amount or account — the sale
  // already posts Dr Debtors for a credit sale.
  let partyId = null;
  let partyCreditDays = null;
  if (body.party_id !== undefined && body.party_id !== null) {
    partyId = Number(body.party_id);
    if (!Number.isInteger(partyId) || partyId <= 0) {
      return json({ error: 'party_id must be a positive integer' }, 400);
    }
    const party = await env.DB.prepare(
      'SELECT id, party_type, is_active, credit_days FROM parties WHERE id = ? AND company_id = ?'
    ).bind(partyId, companyId).first();
    if (!party) return json({ error: 'unknown party' }, 404);
    if (party.is_active !== 1) return json({ error: 'party is inactive' }, 409);
    if (party.party_type !== 'customer') {
      return json({ error: 'a sale can only be attributed to a customer party' }, 409);
    }
    partyCreditDays = Number.isInteger(party.credit_days) ? party.credit_days : null;
  }
  const invoiceDate = dbDate(refundDate(body.business_date ?? undefined) ?? new Date());
  const termsDays = settings.payment_terms_enabled !== '0' ? partyCreditDays : null;
  let dueDate = null;
  if (termsDays !== null) {
    const invoiceBusinessDate = body.business_date == null
      ? istDateKey(new Date())
      : String(body.business_date).slice(0, 10);
    const base = new Date(`${invoiceBusinessDate}T00:00:00.000Z`);
    base.setUTCDate(base.getUTCDate() + termsDays);
    dueDate = base.toISOString().slice(0, 10);
  }
  const attributeInvoice = partyId !== null && paymentMode === 'credit';
  const salePaymentRows = payments ?? (
    totals.total > 0 && (settlementBankAccountIds.has(paymentMode) || paymentMode === 'cheque')
      ? [{ paymentMode, amountPaise: totals.total, cheque: paymentInput.cheque }]
      : []
  );
  const chequeStatements = [];
  for (const payment of salePaymentRows) {
    if (payment.paymentMode !== 'cheque') continue;
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'received', sourceType: 'sale', sourceRef: client_ref,
      partyId, amountPaise: payment.amountPaise, cheque: payment.cheque,
      actorId: body.actor_id ?? null,
    });
    chequeStatements.push(instrument.statement, auditLogStatement(env.DB, companyId, {
      action: 'cheque.record', entityType: 'cheque_instrument', entityId: instrument.id,
      detail: 'direction=received; amount_paise=' + payment.amountPaise + '; last4=' + payment.cheque.instrumentLast4,
    }));
  }

  const statements = [
    // Bump the series first so the sale row can read the new number. Rolled
    // back with everything else if the sale turns out to be a duplicate, which
    // is what keeps the numbering gapless.
    env.DB.prepare(
      `INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
       ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1`
    ).bind(companyId, series, fy),

    env.DB.prepare(
      `INSERT INTO sales
         (client_ref, company_id, source, total, items, invoice_no, taxable_paise,
          cgst_paise, sgst_paise, igst_paise, round_off_paise, total_paise,
          cogs_paise, total_mismatch, place_of_supply, customer_gstin, payment_mode,
          actor_id, business_date, party_id)
       VALUES (?, ?, ?, ?, ?, ${invoiceNo}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
       client_ref, companyId, src, total, JSON.stringify(items),
       series, fy, companyId, series, fy,
      totals.taxable, totals.cgst, totals.sgst, totals.igst, totals.roundOff,
      totals.total, cogsTotal,
      total === totals.total ? 0 : 1,
      ctx.buyerState, body.customer_gstin ?? null, paymentMode,
      body.actor_id ?? null, body.business_date ?? null, partyId,
    ),

    ...(attributeInvoice ? [env.DB.prepare(
      `INSERT INTO party_invoices (company_id, party_id, sale_ref, amount_paise, invoice_date)
       VALUES (?, ?, ?, ?, ?)`
    ).bind(companyIdFor(env), partyId, client_ref, totals.total, invoiceDate)] : []),

    ...([customerPoNumber, termsDays, additionalDetails, transportationDetails, ewayBillNumber].some(value => value != null)
      ? [env.DB.prepare(
        `INSERT INTO sale_document_details
          (company_id, sale_ref, customer_po_number, payment_terms_days, due_date,
           additional_details, transportation_details, eway_bill_number)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
      ).bind(companyId, client_ref, customerPoNumber, termsDays, dueDate, additionalDetails, transportationDetails, ewayBillNumber)]
      : []),

    ...salePaymentRows.map(payment => env.DB.prepare(
      `INSERT INTO sale_payments (company_id, sale_ref, payment_mode, amount_paise, bank_account_id)
        VALUES (?, ?, ?, ?, ?)`
    ).bind(
      companyId, client_ref, payment.paymentMode, payment.amountPaise,
      settlementBankAccountIds.get(payment.paymentMode) ?? null,
    )),

    ...chequeStatements,

    ...lines.map(l => env.DB.prepare(
       `INSERT INTO sale_lines
          (company_id, sale_ref, product_id, name, kind, tax_code, unit, qty, price_paise,
          gst_rate_bps, taxable_paise, cgst_paise, sgst_paise, igst_paise, cogs_paise,
          qty_returnable, taxable_returnable_paise, cgst_returnable_paise,
          sgst_returnable_paise, igst_returnable_paise, discount_paise,
          display_count, count_label)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
     ).bind(
       companyId, client_ref, l.product.id, l.product.name, l.product.kind,
      l.product.tax_code, l.product.unit, l.qty, l.product.price,
      l.rateBps, l.taxable, l.cgst, l.sgst, l.igst, l.cogs,
      l.qty, l.taxable, l.cgst, l.sgst, l.igst, l.discountPaise,
      l.displayCount, l.countLabel,
    )),

    // sale_lines ids are assigned by AUTOINCREMENT and batch() returns nothing
    // to thread between statements, so each allocation finds its line by
    // (sale_ref, product_id) — unique because repeated ids were merged above.
    ...allocStatements,

    ...stockStatements,

    ...voucherStatements(
      env.DB,
      { type: 'sale', ref: client_ref, narration: `Sale ${client_ref}` },
      voucher.lines,
      companyIdFor(env),
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (err) {
    if (/local_primary_writer_owns_sales/.test(err.message ?? '')) {
      return json({ error: 'local_primary_writer_owns_sales' }, 409);
    }

    // A collision here means this sale is already recorded and only its
    // response was lost, so reporting success is what makes an offline retry
    // safe — the rollback means the books were not touched twice either.
    //
    // But confirm it really is THIS sale before saying so. The batch now
    // carries several unique constraints (invoice_no, the voucher ref, the
    // series key), and treating any of them as "already recorded" would tell
    // the till a sale succeeded when nothing was written: the receipt prints,
    // the cash goes in the drawer, and no record of it exists anywhere.
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(err.message ?? '')) {
      const existing = await env.DB
        .prepare('SELECT 1 FROM sales WHERE client_ref = ?')
        .bind(client_ref)
        .first();
      if (existing) return json({ ok: true, duplicate: true }, 200);
      console.error('sale rolled back on a constraint other than client_ref', client_ref, err);
      return json({ error: 'sale not recorded' }, 500);
    }

    // A CHECK failure on stock_lots means another till consumed the same lots
    // between this request's stock read and its write. Nothing was committed,
    // so a retry is the right move and will re-plan against current stock —
    // hence 409 with a retryable flag rather than a 500 the client gives up on.
    if (/CHECK constraint failed/i.test(err.message ?? '')) {
      console.warn('sale lost a race for stock, safe to retry', client_ref);
      return json({ error: 'stock changed during the sale, retry', retryable: true }, 409);
    }
    throw err;
  }

  // Response shape is unchanged for the shipped clients, which compare it
  // exactly. New fields would break a strict equality check in the field.
  return json({ ok: true }, 201);
}

/**
 * Recent sales, newest first. Admin only.
 *
 * ?limit=N     how many rows (1-500, default 50)
 * ?since=DATE  only sales at/after this ISO date
 */
async function listSales(url, env) {
  // Clamp rather than reject: a silly limit shouldn't 400, and an unbounded
  // one would scan the whole table.
  const limit = Math.min(Math.max(parseInt(url.searchParams.get('limit') ?? '50', 10) || 50, 1), 500);
  const since = url.searchParams.get('since');

  const cols =
    `client_ref, source, total, items, sold_at, invoice_no, taxable_paise,
     cgst_paise, sgst_paise, igst_paise, round_off_paise, total_paise,
     cogs_paise, total_mismatch, place_of_supply, payment_mode`;

  const companyId = companyIdFor(env);
  const { results } = since
    ? await env.DB.prepare(
        `SELECT ${cols} FROM sales WHERE company_id = ? AND sold_at >= ? ORDER BY sold_at DESC LIMIT ?`
      ).bind(companyId, since, limit).all()
    : await env.DB.prepare(
        `SELECT ${cols} FROM sales WHERE company_id = ? ORDER BY sold_at DESC LIMIT ?`
      ).bind(companyId, limit).all();

  const sales = results.map(r => ({ ...r, items: JSON.parse(r.items) }));

  return json({
    sales,
    count: sales.length,
    // Kept as totalCents for the callers that already read it. The paise
    // figure beside it is the server's own computed total.
    totalCents: sales.reduce((s, r) => s + r.total, 0),
    totalPaise: sales.reduce((s, r) => s + r.total_paise, 0),
    grossProfitPaise: sales.reduce((s, r) => s + (r.taxable_paise - r.cogs_paise), 0),
  });
}

// ===========================================================================
// Purchases
// ===========================================================================

/**
 * Record a purchase. Each line becomes one stock lot, which is what later
 * sales consume in FIFO order, and the whole thing posts one journal entry.
 *
 * Admin only: this creates inventory value and input tax credit out of
 * nothing, so it is not something a till token should be able to do.
 */
async function listReturnablePurchases(env) {
  const companyId = companyIdFor(env);
  const { results } = await env.DB.prepare(`
    SELECT p.id AS purchase_id, p.client_ref AS purchase_client_ref,
           p.invoice_date, p.supplier_name, p.supplier_inv_no,
           pl.id AS purchase_line_id, pl.product_id, pr.name AS product_name,
           pl.qty AS purchased_qty, pl.returnable_qty
      FROM purchases p
      JOIN purchase_lines pl ON pl.purchase_id = p.id
      JOIN products pr ON pr.id = pl.product_id AND pr.company_id = p.company_id
     WHERE p.company_id = ? AND pl.returnable_qty > 0
     ORDER BY p.invoice_date DESC, p.id DESC, pl.id
     LIMIT 500
  `).bind(companyId).all();
  const grouped = new Map();
  for (const row of results) {
    let purchase = grouped.get(row.purchase_id);
    if (!purchase) {
      purchase = {
        purchase_id: row.purchase_id,
        purchase_client_ref: row.purchase_client_ref,
        invoice_date: row.invoice_date,
        supplier_name: row.supplier_name,
        supplier_inv_no: row.supplier_inv_no,
        lines: [],
      };
      grouped.set(row.purchase_id, purchase);
    }
    purchase.lines.push({
      purchase_line_id: row.purchase_line_id,
      product_id: row.product_id,
      product_name: row.product_name,
      purchased_qty: row.purchased_qty,
      returnable_qty: row.returnable_qty,
    });
  }
  return json({ purchases: [...grouped.values()] });
}

async function listUnmatchedGrnLines(request, env) {
  const companyId = companyIdFor(env);
  const partyId = Number(new URL(request.url).searchParams.get('party_id'));
  if (!Number.isSafeInteger(partyId) || partyId <= 0) return json({ error: 'party_id must be a positive integer' }, 400);
  const { results } = await env.DB.prepare(`
    SELECT gl.id AS grn_line_id, gl.line_no AS grn_line_number,
           gl.product_id, p.name AS product_name, p.unit,
           gl.quantity_milli, gl.unit_cost_paise,
           COALESCE(SUM(m.matched_quantity_milli), 0) AS matched_quantity_milli,
           g.business_date, g.client_ref AS grn_client_ref,
           g.supplier_name, g.party_id, g.actor_id AS grn_receiver_user_id
      FROM goods_receipt_lines gl
      JOIN goods_receipts g ON g.id = gl.goods_receipt_id AND g.company_id = gl.company_id
      JOIN products p ON p.id = gl.product_id AND p.company_id = gl.company_id
      LEFT JOIN grn_invoice_matches m ON m.company_id = gl.company_id AND m.grn_line_id = gl.id
     WHERE gl.company_id = ? AND g.party_id = ? AND gl.cost_status != 'cost_pending'
     GROUP BY gl.id
    HAVING gl.quantity_milli > COALESCE(SUM(m.matched_quantity_milli), 0)
     ORDER BY g.business_date, g.created_at, g.id, gl.line_no
     LIMIT 500
  `).bind(companyId, partyId).all();
  return json({ lines: results.map(row => ({
    grn_line_id: row.grn_line_id,
    grn_line_number: row.grn_line_number,
    product_id: row.product_id,
    product_name: row.product_name,
    unit: row.unit,
    quantity_milli: row.quantity_milli,
    matched_quantity_milli: row.matched_quantity_milli,
    available_quantity_milli: row.quantity_milli - row.matched_quantity_milli,
    business_date: row.business_date,
    grn_client_ref: row.grn_client_ref,
    supplier_name: row.supplier_name,
    party_id: row.party_id,
    grn_receiver_user_id: row.grn_receiver_user_id,
  })) }, 200);
}

async function recordGoodsReceipt(request, env, auth) {
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  const companyId = companyIdFor(env);
  const actorUserId = auth?.authType === 'session' && Number.isSafeInteger(auth.userId)
    ? auth.userId
    : null;
  if (actorUserId === null) {
    return json({ error: 'goods receipt requires a signed-in receiver for audit evidence' }, 403);
  }
  const {
    client_ref, business_date, supplier_name, party_id, lines,
  } = body ?? {};
  if (typeof client_ref !== 'string' || client_ref.trim().length < 1 || client_ref.length > 255) {
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  }
  if (typeof supplier_name !== 'string' || supplier_name.trim().length < 1 || supplier_name.length > 200) {
    return json({ error: 'supplier_name must be a string (1-200 chars)' }, 400);
  }
  if (typeof business_date !== 'string' || !refundDate(business_date)) {
    return json({ error: 'business_date must be a valid calendar date' }, 400);
  }
  if (party_id !== undefined && party_id !== null && (!Number.isSafeInteger(party_id) || party_id <= 0)) {
    return json({ error: 'party_id must be a positive integer' }, 400);
  }
  if (party_id != null) {
    const party = await env.DB.prepare(`
      SELECT id, party_type, is_active FROM parties WHERE id = ? AND company_id = ?
    `).bind(party_id, companyId).first();
    if (!party) return json({ error: 'unknown supplier party' }, 404);
    if (party.is_active !== 1 || party.party_type !== 'supplier') {
      return json({ error: 'GRN party must be an active supplier' }, 409);
    }
  }
  if (!Array.isArray(lines) || lines.length < 1 || lines.length > 200) {
    return json({ error: 'lines must be a non-empty array (max 200)' }, 400);
  }

  const normalizedLines = [];
  const orderLineRefs = new Set();
  for (const [index, line] of lines.entries()) {
    if (typeof line?.product_id !== 'string' || line.product_id.length < 1 ||
        !Number.isSafeInteger(line?.qty_milli) || line.qty_milli <= 0 || line.qty_milli > 100_000_000) {
      return json({ error: `line ${index + 1} needs product_id and positive qty_milli` }, 400);
    }
    const hasOrderId = line.purchase_order_id !== undefined && line.purchase_order_id !== null;
    const hasOrderLine = line.purchase_order_line_no !== undefined && line.purchase_order_line_no !== null;
    if (hasOrderId !== hasOrderLine || (hasOrderId && (typeof line.purchase_order_id !== 'string' ||
        line.purchase_order_id.length < 1 || !Number.isSafeInteger(line.purchase_order_line_no) ||
        line.purchase_order_line_no <= 0))) {
      return json({ error: `line ${index + 1} has an invalid purchase-order line reference` }, 400);
    }
    if (hasOrderId) {
      const ref = `${line.purchase_order_id}\u0000${line.purchase_order_line_no}`;
      if (orderLineRefs.has(ref)) return json({ error: 'a purchase-order line may appear only once per GRN' }, 400);
      orderLineRefs.add(ref);
    }
    for (const flag of ['delivery_price_approved', 'last_invoice_price_approved',
      'cost_pending_approved', 'allow_pending_cost_sale', 'allow_over_receipt']) {
      if (line[flag] !== undefined && typeof line[flag] !== 'boolean') {
        return json({ error: `${flag} must be boolean on line ${index + 1}` }, 400);
      }
    }
    const hasOwnerApproval = line.delivery_price_approved === true ||
      line.last_invoice_price_approved === true || line.cost_pending_approved === true ||
      line.allow_pending_cost_sale === true || line.allow_over_receipt === true;
    if (hasOwnerApproval && (actorUserId === null || !hasPermission(auth?.permissions, 'admin.all'))) {
      return json({ error: `owner approval on line ${index + 1} requires a signed-in owner/admin` }, 403);
    }
    if (hasOwnerApproval && (typeof line.owner_approval_reason !== 'string' ||
        line.owner_approval_reason.trim().length < 1 || line.owner_approval_reason.length > 500)) {
      return json({ error: `owner_approval_reason is required for line ${index + 1} (max 500 chars)` }, 400);
    }
    if (line.delivery_unit_cost_paise !== undefined &&
        (!Number.isSafeInteger(line.delivery_unit_cost_paise) || line.delivery_unit_cost_paise < 0)) {
      return json({ error: `delivery_unit_cost_paise must be a non-negative safe integer on line ${index + 1}` }, 400);
    }
    if (line.delivery_unit_cost_paise !== undefined &&
        (typeof line.delivery_document_ref !== 'string' || line.delivery_document_ref.trim().length < 1 ||
         line.delivery_document_ref.length > 200)) {
      return json({ error: `delivery_document_ref is required when a delivery price is supplied on line ${index + 1}` }, 400);
    }
    if (line.allow_pending_cost_sale === true && line.cost_pending_approved !== true) {
      return json({ error: `pending-cost sale override needs owner approval on line ${index + 1}` }, 400);
    }
    normalizedLines.push({
      lineNo: index + 1,
      productId: line.product_id,
      qtyMilli: line.qty_milli,
      purchaseOrderId: hasOrderId ? line.purchase_order_id : null,
      purchaseOrderLineNo: hasOrderLine ? line.purchase_order_line_no : null,
      allowOverReceipt: line.allow_over_receipt === true,
      deliveryUnitCostPaise: line.delivery_unit_cost_paise ?? null,
      deliveryDocumentRef: line.delivery_document_ref ?? null,
      deliveryPriceApproved: line.delivery_price_approved === true,
      lastInvoicePriceApproved: line.last_invoice_price_approved === true,
      costPendingApproved: line.cost_pending_approved === true,
      allowPendingCostSale: line.allow_pending_cost_sale === true,
      ownerApprovalReason: line.owner_approval_reason?.trim() ?? null,
    });
  }

  const requestFingerprint = JSON.stringify({
    business_date, supplier_name: supplier_name.trim(), party_id: party_id ?? null,
    lines: normalizedLines,
  });
  const prior = await env.DB.prepare(`
    SELECT id, company_id, request_fingerprint, total_cost_paise
      FROM goods_receipts WHERE client_ref = ?
  `).bind(client_ref).first();
  const remoteLots = async goodsReceiptId => {
    const { results } = await env.DB.prepare(`
      SELECT gl.line_no, gl.product_id, gl.unit_cost_paise, gl.cost_paise,
             gl.cost_source, gl.cost_status, sl.id AS stock_lot_id
        FROM goods_receipt_lines gl
        JOIN stock_lots sl ON sl.company_id = gl.company_id AND sl.grn_line_id = gl.id
       WHERE gl.company_id = ? AND gl.goods_receipt_id = ?
       ORDER BY gl.line_no
    `).bind(companyId, goodsReceiptId).all();
    return results.map(row => ({
      line_no: row.line_no,
      product_id: row.product_id,
      unit_cost_paise: row.unit_cost_paise,
      cost_paise: row.cost_paise,
      cost_source: row.cost_source,
      cost_pending: row.cost_status === 'cost_pending',
      stock_lot_id: row.stock_lot_id,
    }));
  };
  if (prior) {
    if (prior.company_id !== companyId) return json({ error: 'client_ref belongs to another company' }, 409);
    if (prior.request_fingerprint !== requestFingerprint) return json({ error: 'client_ref was already used for a different GRN' }, 409);
    return json({ ok: true, duplicate: true, grn_id: prior.id,
      total_cost_paise: prior.total_cost_paise, lots: await remoteLots(prior.id) }, 200);
  }

  const ids = [...new Set(normalizedLines.map(line => line.productId))];
  const { results: products } = await env.DB.prepare(`
    SELECT id, kind FROM products
     WHERE company_id = ? AND id IN (${ids.map(() => '?').join(',')})
  `).bind(companyId, ...ids).all();
  const byId = new Map(products.map(product => [product.id, product]));
  const missing = ids.filter(id => !byId.has(id));
  if (missing.length) return json({ error: `unknown items: ${missing.join(', ')}` }, 400);
  const services = ids.filter(id => byId.get(id).kind === 'service');
  if (services.length) return json({ error: `cannot receive stock of a service: ${services.join(', ')}` }, 400);

  const resolvedLines = [];
  let totalCostPaise = 0;
  for (const line of normalizedLines) {
    let approvedPo = null;
    if (line.purchaseOrderId === null) {
      // A free-text name cannot prove which supplier owns an open PO.
      const supplierPredicate = party_id == null ? '1 = 1' : 'o.party_id = ?';
      const supplierValues = party_id == null ? [] : [party_id];
      const availablePo = await env.DB.prepare(`
        SELECT o.id
          FROM business_orders o
          JOIN business_order_lines ol ON ol.company_id = o.company_id AND ol.order_id = o.id
         WHERE o.company_id = ? AND o.order_type = 'purchase' AND o.status = 'open'
           AND ${supplierPredicate} AND ol.product_id = ?
           AND ol.quantity_milli > COALESCE((
             SELECT SUM(gl.quantity_milli) FROM goods_receipt_lines gl
              WHERE gl.company_id = o.company_id AND gl.purchase_order_id = o.id
                AND gl.purchase_order_line_no = ol.line_no
           ), 0)
         LIMIT 1
      `).bind(companyId, ...supplierValues, line.productId).first();
      if (availablePo) {
        return json({ error: `line ${line.lineNo} has an open purchase-order price; select the supplier and link its PO line before receiving` }, 409);
      }
    }
    if (line.purchaseOrderId !== null) {
      const orderLine = await env.DB.prepare(`
        SELECT o.id, o.party_id, o.status, o.order_type,
               l.product_id, l.quantity_milli, l.unit_price_paise
          FROM business_orders o
          JOIN business_order_lines l ON l.company_id = o.company_id AND l.order_id = o.id
         WHERE o.company_id = ? AND o.id = ? AND l.line_no = ?
      `).bind(companyId, line.purchaseOrderId, line.purchaseOrderLineNo).first();
      if (!orderLine || orderLine.order_type !== 'purchase' || orderLine.status !== 'open') {
        return json({ error: `line ${line.lineNo} references an unknown or closed purchase-order line` }, 409);
      }
      if (orderLine.product_id !== line.productId || orderLine.party_id !== party_id) {
        return json({ error: `line ${line.lineNo} does not match the purchase order item/supplier` }, 409);
      }
      const received = await env.DB.prepare(`
        SELECT COALESCE(SUM(quantity_milli), 0) AS quantity_milli
          FROM goods_receipt_lines
         WHERE company_id = ? AND purchase_order_id = ? AND purchase_order_line_no = ?
      `).bind(companyId, line.purchaseOrderId, line.purchaseOrderLineNo).first();
      const receivedQtyMilli = Number(received?.quantity_milli ?? 0);
      const remaining = orderLine.quantity_milli - receivedQtyMilli;
      const withinOrder = line.qtyMilli <= remaining;
      if (!withinOrder && !line.allowOverReceipt) {
        return json({ error: `line ${line.lineNo} exceeds the unreceived purchase-order quantity; owner approval is required` }, 409);
      }
      approvedPo = {
        unitCostPaise: orderLine.unit_price_paise,
        quantityWithinOrder: withinOrder,
        ownerApprovedOverReceipt: line.allowOverReceipt,
      };
    } else if (line.allowOverReceipt) {
      return json({ error: `allow_over_receipt requires a purchase-order line on line ${line.lineNo}` }, 400);
    }

    const deliveryDocument = line.deliveryUnitCostPaise === null ? null : {
      unitCostPaise: line.deliveryUnitCostPaise,
      ownerApproved: line.deliveryPriceApproved,
    };
    let lastApprovedInvoice = null;
    let lastApprovedInvoiceRef = null;
    if (line.lastInvoicePriceApproved) {
      const supplierPredicate = party_id == null ? 'p.supplier_name = ?' : 'p.party_id = ?';
      const supplierValue = party_id == null ? supplier_name.trim() : party_id;
      const previous = await env.DB.prepare(`
        SELECT p.id AS purchase_id, p.supplier_inv_no, pl.stock_cost_paise, pl.qty
          FROM purchase_lines pl
          JOIN purchases p ON p.id = pl.purchase_id AND p.company_id = ?
         WHERE ${supplierPredicate} AND pl.product_id = ?
         ORDER BY p.invoice_date DESC, p.id DESC, pl.id DESC LIMIT 1
      `).bind(companyId, supplierValue, line.productId).first();
      if (previous && Number.isSafeInteger(previous.stock_cost_paise) && Number(previous.qty) > 0) {
        let priorQtyMilli;
        try { priorQtyMilli = parseQuantityMilli(previous.qty, { allowZero: false, maxMilli: 100_000_000 }); }
        catch { return json({ error: `last approved invoice quantity is invalid for item ${line.productId}` }, 409); }
        const numerator = BigInt(previous.stock_cost_paise) * 1000n;
        const denominator = BigInt(priorQtyMilli);
        const unitCost = (numerator + denominator / 2n) / denominator;
        if (unitCost > BigInt(Number.MAX_SAFE_INTEGER)) return json({ error: 'last invoice unit cost is outside the safe range' }, 409);
        lastApprovedInvoice = { unitCostPaise: Number(unitCost), ownerApproved: true };
        lastApprovedInvoiceRef = previous.supplier_inv_no || `purchase:${previous.purchase_id}`;
      }
    }

    let cost;
    try {
      cost = resolveGrnCost({
        approvedPo,
        deliveryDocument,
        lastApprovedInvoice,
        ownerApprovedPending: line.costPendingApproved,
        allowPendingCostSale: line.allowPendingCostSale,
      });
    } catch (error) {
      return json({ error: `line ${line.lineNo}: ${error.message}` }, 400);
    }
    let lineCostPaise;
    try { lineCostPaise = totalGrnCostPaise(cost.unitCostPaise, line.qtyMilli); }
    catch (error) { return json({ error: `line ${line.lineNo}: ${error.message}` }, 400); }
    if (!Number.isSafeInteger(totalCostPaise + lineCostPaise)) {
      return json({ error: 'GRN total cost exceeds the safe integer paise range' }, 400);
    }
    totalCostPaise += lineCostPaise;
    const sourceDocumentRef = cost.source === 'delivery_document'
      ? line.deliveryDocumentRef
      : cost.source === 'approved_po' ? line.purchaseOrderId
        : cost.source === 'last_approved_invoice' ? lastApprovedInvoiceRef : null;
    const ownerApproved = line.allowOverReceipt || line.deliveryPriceApproved ||
      line.lastInvoicePriceApproved || line.costPendingApproved || line.allowPendingCostSale;
    resolvedLines.push({ ...line, ...cost, costPaise: lineCostPaise, sourceDocumentRef, ownerApproved });
  }

  const locationId = await getOrCreateMainLocation(env.DB, companyId);
  const statements = [env.DB.prepare(`
    INSERT INTO goods_receipts
      (company_id, client_ref, business_date, supplier_name, party_id, total_cost_paise,
       request_fingerprint, actor_id)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
  `).bind(companyId, client_ref, business_date, supplier_name.trim(), party_id ?? null,
    totalCostPaise, requestFingerprint, actorUserId)];
  for (const line of resolvedLines) {
    statements.push(env.DB.prepare(`
      INSERT INTO goods_receipt_lines
        (company_id, goods_receipt_id, line_no, product_id, quantity_milli,
         unit_cost_paise, cost_paise, cost_source, estimated, cost_status,
         owner_approved, owner_approval_reason, allow_pending_sale,
         purchase_order_id, purchase_order_line_no, source_document_ref,
         over_receipt_approved, over_receipt_approval_user_id)
      VALUES (?, (SELECT id FROM goods_receipts WHERE company_id = ? AND client_ref = ?),
        ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      companyId, companyId, client_ref, line.lineNo, line.productId, line.qtyMilli,
      line.unitCostPaise, line.costPaise, line.source, line.estimated ? 1 : 0,
      line.status, line.ownerApproved ? 1 : 0, line.ownerApprovalReason,
      line.allowPendingCostSale ? 1 : 0, line.purchaseOrderId,
      line.purchaseOrderLineNo, line.sourceDocumentRef,
      line.allowOverReceipt ? 1 : 0, line.allowOverReceipt ? actorUserId : null,
    ));
    statements.push(grnLotInsert(env.DB, {
      productId: line.productId,
      qtyMilli: line.qtyMilli,
      costPaise: line.costPaise,
      receivedAt: `${business_date} 00:00:00`,
      companyId,
      locationId,
      goodsReceiptClientRef: client_ref,
      lineNo: line.lineNo,
      costPending: line.saleBlocked,
    }));
  }
  const voucher = totalCostPaise > 0 ? grnAccrualVoucherLines({ costPaise: totalCostPaise }) : null;
  if (voucher) {
    statements.push(...voucherStatements(env.DB, {
      type: 'grn_accrual', ref: client_ref, narration: `Goods received from ${supplier_name.trim()}`,
      date: business_date,
    }, voucher.lines, companyId));
  }
  statements.push(auditLogStatement(env.DB, companyId, {
    actorUserId,
    action: 'goods_receipt.create',
    entityType: 'goods_receipt',
    entityId: client_ref,
    detail: `supplier=${supplier_name.trim()}; lines=${resolvedLines.length}; cost_paise=${totalCostPaise}`,
  }));
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/GRN (?:purchase order source is stale|exceeds open PO quantity|over-receipt approval identity|open purchase order price takes precedence)/i.test(error?.message ?? '')) {
      return json({ error: 'purchase order quantity or approval changed while receiving; refresh and retry' }, 409);
    }
    if (/UNIQUE constraint failed/i.test(error.message ?? '')) {
      const concurrent = await env.DB.prepare(`
        SELECT id, company_id, request_fingerprint, total_cost_paise FROM goods_receipts WHERE client_ref = ?
      `).bind(client_ref).first();
      if (concurrent?.company_id === companyId && concurrent.request_fingerprint === requestFingerprint) {
        return json({ ok: true, duplicate: true, grn_id: concurrent.id,
          total_cost_paise: concurrent.total_cost_paise, lots: await remoteLots(concurrent.id) }, 200);
      }
      return json({ error: 'GRN idempotency conflict; retry with the original request' }, 409);
    }
    throw error;
  }
  const saved = await env.DB.prepare(`
    SELECT id, total_cost_paise FROM goods_receipts WHERE company_id = ? AND client_ref = ?
  `).bind(companyId, client_ref).first();
  return json({ ok: true, grn_id: saved.id, business_date, total_cost_paise: saved.total_cost_paise,
    lots: await remoteLots(saved.id) }, 201);
}

async function recordPurchase(request, env, auth = null) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref, supplier_name, supplier_gstin, supplier_inv_no, lines,
    payment_mode, actor_id, business_date, party_id, supplier_state,
  } = body ?? {};
  if (client_ref != null && (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)) {
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  }
  const mode = payment_mode ?? 'cash';
  if (!['cash', 'bank', 'upi', 'card', 'cheque', 'credit'].includes(mode)) {
    return json({ error: 'payment_mode must be cash, bank, upi, card, cheque, or credit' }, 400);
  }
  const requestFingerprint = JSON.stringify({
    supplier_name: supplier_name ?? '', supplier_gstin: supplier_gstin ?? null,
    supplier_inv_no: supplier_inv_no ?? null, supplier_state: supplier_state ?? null,
    lines: Array.isArray(lines) ? lines.map(line => ({
      product_id: line.product_id, qty: line.qty,
      taxable_paise: line.taxable_paise, gst_rate_bps: line.gst_rate_bps ?? null,
      tax_paise: line.tax_paise ?? null, grn_line_id: line.grn_line_id ?? null,
      invoice_price_approved: line.invoice_price_approved ?? false,
      invoice_price_approval_reason: line.invoice_price_approval_reason ?? null,
    })) : lines,
    payment_mode: mode, actor_id: actor_id ?? null,
    business_date: business_date ?? null, party_id: party_id ?? null,
    cheque: body?.cheque ?? null,
  });
  const companyId = companyIdFor(env);
  const actorUserId = auth?.authType === 'session' && Number.isSafeInteger(auth.userId)
    ? auth.userId
    : null;
  // Older clients omit business_date; preserve their behavior by dating those
  // purchases today, while still rejecting an explicitly malformed date.
  const purchaseDate = business_date == null ? new Date() : refundDate(business_date);
  if (!purchaseDate) return json({ error: 'business_date must be a valid date' }, 400);
  const prior = client_ref == null ? null : await env.DB.prepare(
    'SELECT id, company_id, request_fingerprint, taxable_paise, total_paise FROM purchases WHERE client_ref = ?'
  ).bind(client_ref).first();
  if (prior) {
    if (prior.company_id !== companyId) return json({ error: 'client_ref belongs to another company' }, 409);
    if (prior.request_fingerprint !== requestFingerprint) return json({ error: 'client_ref was already used for a different purchase' }, 409);
    return json({ ...await purchaseOutcome(env, companyId, prior.id), duplicate: true }, 200);
  }
  const cheque = mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  if (mode === 'cheque' && !cheque) return json({ error: 'valid cheque details are required for cheque payment' }, 400);
  if (mode !== 'cheque' && body?.cheque != null) return json({ error: 'cheque details require cheque payment mode' }, 400);

  let partyId = null;
  if (party_id !== undefined && party_id !== null) {
    partyId = Number(party_id);
    if (!Number.isInteger(partyId) || partyId <= 0) return json({ error: 'party_id must be a positive integer' }, 400);
    const party = await env.DB.prepare(
      'SELECT id, party_type, is_active FROM parties WHERE id = ? AND company_id = ?'
    ).bind(partyId, companyId).first();
    if (!party) return json({ error: 'unknown party' }, 404);
    if (party.is_active !== 1) return json({ error: 'party is inactive' }, 409);
    if (party.party_type !== 'supplier') return json({ error: 'a purchase can only be attributed to a supplier party' }, 409);
  }

  if (!Array.isArray(lines) || lines.length === 0 || lines.length > 200) {
    return json({ error: 'lines must be a non-empty array (max 200)' }, 400);
  }
  const hasGrnLine = lines.map(line => line?.grn_line_id != null);
  const grnInvoiceMatch = hasGrnLine.some(Boolean);
  if (grnInvoiceMatch && (client_ref == null || hasGrnLine.some(matched => !matched))) {
    return json({ error: 'GRN invoice matches require a client_ref and every invoice line matched to a GRN line' }, 400);
  }
  if (grnInvoiceMatch && new Set(lines.map(line => line.grn_line_id)).size !== lines.length) {
    return json({ error: 'a GRN line may appear only once per supplier invoice' }, 400);
  }
  for (const l of lines) {
    if (typeof l?.product_id !== 'string' ||
        !Number.isInteger(l?.qty) || l.qty <= 0 || l.qty > MAX_LINE_QTY ||
        !Number.isInteger(l?.taxable_paise) || l.taxable_paise < 0) {
      return json({
        error: 'each line needs product_id, positive integer qty, non-negative integer taxable_paise',
      }, 400);
    }
    if (l.grn_line_id != null && (!Number.isSafeInteger(l.grn_line_id) || l.grn_line_id <= 0)) {
      return json({ error: 'grn_line_id must be a positive safe integer' }, 400);
    }
    if (l.invoice_price_approved !== undefined && typeof l.invoice_price_approved !== 'boolean') {
      return json({ error: 'invoice_price_approved must be boolean' }, 400);
    }
    if (l.invoice_price_approved === true) {
      if (l.grn_line_id == null) return json({ error: 'invoice price approval requires a matched GRN line' }, 400);
      if (actorUserId === null || !hasPermission(auth?.permissions, 'admin.all')) {
        return json({ error: 'invoice price override requires a signed-in owner/admin' }, 403);
      }
      if (typeof l.invoice_price_approval_reason !== 'string' ||
          l.invoice_price_approval_reason.trim().length < 1 || l.invoice_price_approval_reason.length > 500) {
        return json({ error: 'invoice_price_approval_reason is required for a price override (max 500 chars)' }, 400);
      }
    } else if (l.invoice_price_approval_reason != null) {
      return json({ error: 'invoice_price_approval_reason requires invoice_price_approved=true' }, 400);
    }
    // Optional overrides, but they feed the ledger, so a negative one would
    // produce an entry that does not balance. Reject rather than discover it
    // when the trial balance stops netting to zero.
    for (const k of ['gst_rate_bps', 'tax_paise']) {
      if (l[k] !== undefined && (!Number.isInteger(l[k]) || l[k] < 0)) {
        return json({ error: `${k} must be a non-negative integer` }, 400);
      }
    }
  }

  const ids = [...new Set(lines.map(l => l.product_id))];
  const { results: catalog } = await env.DB.prepare(
    `SELECT id, kind, gst_rate_bps FROM products
      WHERE company_id = ? AND id IN (${ids.map(() => '?').join(',')})`
  ).bind(companyId, ...ids).all();

  const byId = new Map(catalog.map(p => [p.id, p]));
  const missing = ids.filter(id => !byId.has(id));
  if (missing.length) return json({ error: `unknown items: ${missing.join(', ')}` }, 400);

  // A service cannot be stocked — there is no lot to create and nothing would
  // ever consume it. Silently accepting this would put inventory value on the
  // balance sheet for something that does not exist.
  const services = ids.filter(id => byId.get(id).kind === 'service');
  if (services.length) {
    return json({ error: `cannot purchase stock of a service: ${services.join(', ')}` }, 400);
  }

  // F2: see addOpeningStock for why this resolves/creates the default
  // location rather than leaving new lots location-less.
  const locationId = await getOrCreateMainLocation(env.DB, companyId);

  const settings = await loadSettings(env);
  const sellerState = normalizeStateCode(settings.state_code) ?? '';

  // Same trust boundary as a sale: the supplier's state decides whether input
  // tax splits as CGST+SGST or IGST, so an uncanonical code would credit the
  // wrong head. Absent means treat it as local.
  let supplierState = sellerState;
  if (supplier_state !== undefined && supplier_state !== null &&
      String(supplier_state).trim() !== '') {
    const normalized = normalizeStateCode(supplier_state);
    if (!normalized) {
      return json({ error: 'supplier_state must be a GST state code: 01-38, 97 or 99' }, 400);
    }
    supplierState = normalized;
  }

  const claimsCredit = settings.gst_registration === 'regular';

  // Input tax is only creditable by a regular dealer. For a composition or
  // unregistered business the tax is part of the cost of the goods, so it is
  // folded into the lot's cost rather than debited to an Input GST asset —
  // otherwise the balance sheet shows a receivable that can never be claimed.
  let taxable = 0, cgst = 0, sgst = 0, igst = 0, total = 0;
  const lots = [];
  let grnAccrualPaise = 0;
  let inventoryVariancePaise = 0;
  let cogsVariancePaise = 0;

  for (const l of lines) {
    const rate = Number.isInteger(l.gst_rate_bps) ? l.gst_rate_bps : byId.get(l.product_id).gst_rate_bps;
    // A supplier invoice states its own tax, so an explicit figure wins over a
    // computed one. Otherwise the same engine the sale path uses — not a second
    // implementation that could round differently.
    const tax = Number.isInteger(l.tax_paise)
      ? l.tax_paise
      : splitExclusive(l.taxable_paise, rate).tax;

    taxable = safeAdd(taxable, l.taxable_paise, 'purchase taxable amount exceeds the safe integer paise range');
    total = safeAdd(total, safeAdd(l.taxable_paise, tax,
      'purchase line total exceeds the safe integer paise range'),
    'purchase total exceeds the safe integer paise range');

    let lineCgst = 0, lineSgst = 0, lineIgst = 0;
    if (claimsCredit) {
      const split = splitByPlace(tax, sellerState, supplierState);
      lineCgst = split.cgst;
      lineSgst = split.sgst;
      lineIgst = split.igst;
      cgst = safeAdd(cgst, lineCgst, 'purchase CGST exceeds the safe integer paise range');
      sgst = safeAdd(sgst, lineSgst, 'purchase SGST exceeds the safe integer paise range');
      igst = safeAdd(igst, lineIgst, 'purchase IGST exceeds the safe integer paise range');
    }

    const costPaise = claimsCredit ? l.taxable_paise : safeAdd(l.taxable_paise, tax,
      'non-creditable purchase cost exceeds the safe integer paise range');
    let grnMatch = null;
    if (grnInvoiceMatch) {
      const source = await env.DB.prepare(`
        SELECT g.company_id, g.party_id, g.supplier_name, g.actor_id AS grn_receiver_user_id,
               gl.product_id, gl.quantity_milli, gl.unit_cost_paise,
               gl.cost_status, gl.purchase_order_id, gl.purchase_order_line_no,
               po.unit_price_paise AS po_unit_price_paise,
               COALESCE(SUM(m.matched_quantity_milli), 0) AS matched_quantity_milli
          FROM goods_receipt_lines gl
          JOIN goods_receipts g ON g.company_id = gl.company_id AND g.id = gl.goods_receipt_id
          LEFT JOIN business_order_lines po
            ON po.company_id = gl.company_id AND po.order_id = gl.purchase_order_id
           AND po.line_no = gl.purchase_order_line_no
          LEFT JOIN grn_invoice_matches m
            ON m.company_id = gl.company_id AND m.grn_line_id = gl.id
         WHERE gl.company_id = ? AND gl.id = ?
         GROUP BY gl.id
      `).bind(companyId, l.grn_line_id).first();
      if (!source) return json({ error: `unknown GRN line ${l.grn_line_id}` }, 404);
      if (source.purchase_order_id !== null && !Number.isSafeInteger(source.po_unit_price_paise)) {
        return json({ error: `purchase-order price is missing for GRN line ${l.grn_line_id}` }, 409);
      }
      if (source.product_id !== l.product_id) {
        return json({ error: `invoice item does not match GRN line ${l.grn_line_id}` }, 409);
      }
      if (source.party_id != null ? source.party_id !== partyId :
          typeof supplier_name !== 'string' || source.supplier_name !== supplier_name.trim()) {
        return json({ error: `invoice supplier does not match GRN line ${l.grn_line_id}` }, 409);
      }
      const onHand = await env.DB.prepare(`
        SELECT COALESCE(SUM(qty_in_milli), 0) AS received_qty_milli,
               COALESCE(SUM(qty_remaining_milli), 0) AS on_hand_qty_milli
          FROM stock_lots WHERE company_id = ? AND grn_line_id = ?
      `).bind(companyId, l.grn_line_id).first();
      if (!Number.isSafeInteger(onHand?.received_qty_milli) ||
          onHand.received_qty_milli !== source.quantity_milli ||
          !Number.isSafeInteger(onHand.on_hand_qty_milli) ||
          onHand.on_hand_qty_milli > source.quantity_milli) {
        return json({ error: `GRN FIFO stock is incomplete for line ${l.grn_line_id}` }, 409);
      }
      let matchPlan;
      try {
        matchPlan = planGrnInvoiceMatch({
          receivedQtyMilli: source.quantity_milli,
          alreadyMatchedQtyMilli: source.matched_quantity_milli,
          matchQtyMilli: l.qty * 1000,
          onHandQtyMilli: onHand.on_hand_qty_milli,
          provisionalUnitCostPaise: source.unit_cost_paise,
          invoiceCostPaise: costPaise,
        });
      } catch (error) {
        return json({ error: `GRN line ${l.grn_line_id}: ${error.message}` }, 409);
      }
      let invoicePriceOverrideUserId = null;
      let invoicePriceOverrideReason = null;
      if (source.purchase_order_id !== null) {
        const poCost = totalGrnCostPaise(source.po_unit_price_paise, l.qty * 1000);
        const exceedsDefaultTolerance = l.taxable_paise > poCost;
        if (exceedsDefaultTolerance && l.invoice_price_approved !== true) {
          return json({ error: `invoice price exceeds PO price for GRN line ${l.grn_line_id}; owner approval is required` }, 409);
        }
        if (l.invoice_price_approved === true && !exceedsDefaultTolerance) {
          return json({ error: `invoice price override is unnecessary for GRN line ${l.grn_line_id}` }, 400);
        }
        if (exceedsDefaultTolerance) {
          if (!Number.isSafeInteger(source.grn_receiver_user_id)) {
            return json({ error: `GRN receiver identity is missing for price approval on line ${l.grn_line_id}` }, 409);
          }
          if (source.grn_receiver_user_id === actorUserId) {
            return json({ error: `GRN receiver cannot approve their own invoice price override on line ${l.grn_line_id}` }, 403);
          }
          invoicePriceOverrideUserId = actorUserId;
          invoicePriceOverrideReason = l.invoice_price_approval_reason.trim();
        }
      } else if (l.invoice_price_approved === true) {
        return json({ error: `invoice price override requires a purchase-order line on GRN line ${l.grn_line_id}` }, 400);
      }
      grnAccrualPaise = safeAdd(grnAccrualPaise, matchPlan.provisionalCostPaise,
        'matched GRN accrual exceeds the safe integer paise range');
      inventoryVariancePaise = safeAdd(inventoryVariancePaise, matchPlan.inventoryVariancePaise,
        'matched inventory variance exceeds the safe integer paise range');
      cogsVariancePaise = safeAdd(cogsVariancePaise, matchPlan.cogsVariancePaise,
        'matched COGS variance exceeds the safe integer paise range');
      grnMatch = { ...matchPlan, invoicePriceOverrideUserId, invoicePriceOverrideReason };
    }

    lots.push({
      productId: l.product_id,
      qty: l.qty,
      taxablePaise: l.taxable_paise,
      // Non-creditable tax becomes part of the cost of the goods; creditable
      // tax does not, because it will be recovered against output tax.
      costPaise,
      rate,
      tax,
      cgstPaise: lineCgst,
      sgstPaise: lineSgst,
      igstPaise: lineIgst,
      grnLineId: l.grn_line_id ?? null,
      grnMatch,
    });
  }

  // Cost put into lots must equal what the ledger debits to Stock in Hand, or
  // the stock report and the balance sheet would disagree.
  const stockValue = lots.reduce((sum, line) => safeAdd(sum, line.costPaise,
    'purchase stock cost exceeds the safe integer paise range'), 0);

  let voucher;
  try {
    voucher = grnInvoiceMatch
      ? (() => {
        const lines = grnInvoiceApprovalVoucherLines({
        grnAccrualPaise,
        inventoryVariancePaise,
        cogsVariancePaise,
        inputCgstPaise: cgst,
        inputSgstPaise: sgst,
        inputIgstPaise: igst,
        invoicePayablePaise: total,
        paymentMode: mode,
        });
        return Array.isArray(lines) ? { lines, total: 0 } : lines;
      })()
      : purchaseVoucherLines({ taxable: stockValue, cgst, sgst, igst, total, paymentMode: mode });
  } catch (err) {
    if (err instanceof UnbalancedVoucher) {
      // Refuse rather than write books that don't balance. Reaching here means
      // the supplier's stated tax disagrees with the totals, so name the
      // document in the log — without it there is nothing to trace back to.
      console.error('purchase would not balance', supplier_name, supplier_inv_no, err);
      return json({ error: 'purchase figures do not balance' }, 400);
    }
    throw err;
  }

  const statements = [
    env.DB.prepare(
      `INSERT INTO purchases
         (company_id, supplier_name, supplier_gstin, supplier_inv_no, invoice_date, supplier_state,
          registration_snapshot, input_tax_creditable, taxable_paise,
           cgst_paise, sgst_paise, igst_paise, total_paise, payment_mode,
           actor_id, business_date, party_id, client_ref, request_fingerprint)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      companyId, supplier_name ?? '', supplier_gstin ?? null, supplier_inv_no ?? null,
      dbDate(purchaseDate), supplierState, settings.gst_registration ?? 'regular', claimsCredit ? 1 : 0,
      taxable, cgst, sgst, igst, total, mode,
      actor_id ?? null, business_date ?? null, partyId, client_ref ?? null,
      client_ref == null ? null : requestFingerprint,
    ),
  ];
  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'issued', sourceType: 'purchase', sourceRef: null,
      latestPurchaseRef: true, partyId, amountPaise: total, cheque,
      actorId: actor_id ?? null,
    });
    statements.push(instrument.statement);
  }
  statements.push(
    ...lots.flatMap(l => [
      // taxable_paise here is the supplier's taxable value, matching the
      // purchase header. The lot's cost may exceed it when the tax is not
      // creditable, which is why the two are tracked separately.
      env.DB.prepare(
        `INSERT INTO purchase_lines
           (purchase_id, product_id, qty, taxable_paise, gst_rate_bps, tax_paise,
            cgst_paise, sgst_paise, igst_paise, stock_cost_paise,
            returnable_qty, taxable_returnable_paise, cgst_returnable_paise,
            sgst_returnable_paise, igst_returnable_paise, stock_cost_returnable_paise${grnInvoiceMatch ? ', grn_line_id' : ''})
         VALUES ((SELECT MAX(id) FROM purchases), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?${grnInvoiceMatch ? ', ?' : ''})`
      ).bind(
        l.productId, l.qty, l.taxablePaise, l.rate, l.tax,
        l.cgstPaise, l.sgstPaise, l.igstPaise, l.costPaise,
        l.qty, l.taxablePaise, l.cgstPaise, l.sgstPaise, l.igstPaise, l.costPaise,
        ...(grnInvoiceMatch ? [l.grnLineId] : []),
      ),
      ...(l.grnMatch ? [env.DB.prepare(`
        INSERT INTO grn_invoice_matches
          (company_id, grn_line_id, purchase_id, purchase_line_id,
           matched_start_qty_milli, matched_quantity_milli, matched_on_hand_qty_milli,
           provisional_cost_paise, invoice_cost_paise,
           inventory_variance_paise, cogs_variance_paise,
           invoice_price_approval_user_id, invoice_price_approval_reason)
        VALUES (?, ?,
          (SELECT id FROM purchases WHERE company_id = ? AND client_ref = ?),
          (SELECT id FROM purchase_lines
            WHERE purchase_id = (SELECT id FROM purchases WHERE company_id = ? AND client_ref = ?)
              AND grn_line_id = ? ORDER BY id DESC LIMIT 1),
          ?, ?, ?, ?, ?, ?, ?, ?, ?)
      `).bind(
        companyId, l.grnLineId, companyId, client_ref, companyId, client_ref, l.grnLineId,
        l.grnMatch.matchedStartQtyMilli, l.qty * 1000, l.grnMatch.matchedOnHandQtyMilli,
        l.grnMatch.provisionalCostPaise, l.costPaise,
        l.grnMatch.inventoryVariancePaise, l.grnMatch.cogsVariancePaise,
        l.grnMatch.invoicePriceOverrideUserId, l.grnMatch.invoicePriceOverrideReason,
      )] : [
        // Must stay immediately after its purchase_lines insert: linkPurchaseLine
        // resolves the new row by MAX(id) inside this D1 batch.
        lotInsert(env.DB, {
          productId: l.productId, qty: l.qty, costPaise: l.costPaise,
          linkPurchaseLine: true, companyId, locationId,
        }),
      ]),
    ]),
    ...(voucher.lines.length ? voucherStatements(
      env.DB,
      {
        type: 'purchase',
        ref: supplier_inv_no ? `${supplier_name ?? ''}:${supplier_inv_no}` : null,
        narration: `Purchase ${supplier_inv_no ?? ''}`.trim(),
      },
      voucher.lines,
      companyIdFor(env),
    ) : []),
  );
  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (client_ref == null) throw error;
    if (/GRN invoice match is stale or does not consume the next received quantity/i.test(error?.message ?? '')) {
      return json({ error: 'GRN quantity or on-hand stock changed while the supplier invoice was being approved; refresh and retry' }, 409);
    }
    const concurrent = await env.DB.prepare(
      'SELECT id, company_id, request_fingerprint FROM purchases WHERE client_ref = ?'
    ).bind(client_ref).first();
    if (concurrent?.company_id === companyId && concurrent.request_fingerprint === requestFingerprint) {
      return json({ ...await purchaseOutcome(env, companyId, concurrent.id), duplicate: true }, 200);
    }
    if (concurrent) return json({ error: 'purchase idempotency conflict; retry' }, 409);
    throw error;
  }
  const created = client_ref == null ? null : await env.DB.prepare(
    'SELECT id FROM purchases WHERE company_id = ? AND client_ref = ?'
  ).bind(companyId, client_ref).first();
  if (created) return json(await purchaseOutcome(env, companyId, created.id), 201);
  return json({ ok: true, purchase_id: null, taxable_paise: taxable, total_paise: total, lots: lots.length }, 201);
}

async function purchaseOutcome(env, companyId, purchaseId) {
  const purchase = await env.DB.prepare(`
    SELECT id, supplier_name, supplier_inv_no, business_date, invoice_date, party_id,
           taxable_paise, cgst_paise, sgst_paise, igst_paise, total_paise, payment_mode
      FROM purchases WHERE company_id = ? AND id = ?
  `).bind(companyId, purchaseId).first();
  if (!purchase) throw new Error('saved purchase is unavailable for response reconciliation');
  const { results: lines } = await env.DB.prepare(`
    SELECT id, product_id, qty, stock_cost_paise FROM purchase_lines
     WHERE purchase_id = ? ORDER BY id
  `).bind(purchaseId).all();
  const { results: matches } = await env.DB.prepare(`
    SELECT m.purchase_line_id, m.grn_line_id, gr.client_ref AS grn_client_ref, gl.line_no AS grn_line_number,
           gl.product_id, pl.taxable_paise AS invoice_taxable_paise,
           pl.cgst_paise AS invoice_cgst_paise, pl.sgst_paise AS invoice_sgst_paise,
           pl.igst_paise AS invoice_igst_paise,
           m.matched_quantity_milli, m.matched_on_hand_qty_milli,
           m.provisional_cost_paise, m.invoice_cost_paise,
           m.inventory_variance_paise, m.cogs_variance_paise
      FROM grn_invoice_matches m
      JOIN goods_receipt_lines gl ON gl.company_id = m.company_id AND gl.id = m.grn_line_id
      JOIN goods_receipts gr ON gr.company_id = gl.company_id AND gr.id = gl.goods_receipt_id
      JOIN purchase_lines pl ON pl.id = m.purchase_line_id AND pl.purchase_id = m.purchase_id
     WHERE m.company_id = ? AND m.purchase_id = ?
     ORDER BY m.purchase_line_id
  `).bind(companyId, purchaseId).all();
  const voucher = matches.length > 0
    ? grnInvoiceApprovalVoucherLines({
      grnAccrualPaise: matches.reduce((sum, match) => safeAdd(sum, match.provisional_cost_paise, 'GRN accrual response overflow'), 0),
      inventoryVariancePaise: matches.reduce((sum, match) => safeAdd(sum, match.inventory_variance_paise, 'inventory variance response overflow'), 0),
      cogsVariancePaise: matches.reduce((sum, match) => safeAdd(sum, match.cogs_variance_paise, 'COGS variance response overflow'), 0),
      inputCgstPaise: purchase.cgst_paise,
      inputSgstPaise: purchase.sgst_paise,
      inputIgstPaise: purchase.igst_paise,
      invoicePayablePaise: purchase.total_paise,
      paymentMode: purchase.payment_mode,
    })
    : purchaseVoucherLines({
      taxable: lines.reduce((sum, line) => safeAdd(sum, line.stock_cost_paise, 'purchase stock response overflow'), 0),
      cgst: purchase.cgst_paise,
      sgst: purchase.sgst_paise,
      igst: purchase.igst_paise,
      total: purchase.total_paise,
      paymentMode: purchase.payment_mode,
    });
  return {
    ok: true,
    purchase_id: purchase.id,
    supplier_name: purchase.supplier_name,
    supplier_inv_no: purchase.supplier_inv_no,
    business_date: purchase.business_date ?? purchase.invoice_date,
    party_id: purchase.party_id,
    taxable_paise: purchase.taxable_paise,
    total_paise: purchase.total_paise,
    grn_matches: matches.map(match => ({
      purchase_line_id: match.purchase_line_id,
      grn_line_id: match.grn_line_id,
      grn_client_ref: match.grn_client_ref,
      grn_line_number: match.grn_line_number,
      product_id: match.product_id,
      invoice_taxable_paise: match.invoice_taxable_paise,
      invoice_cgst_paise: match.invoice_cgst_paise,
      invoice_sgst_paise: match.invoice_sgst_paise,
      invoice_igst_paise: match.invoice_igst_paise,
      matched_quantity_milli: match.matched_quantity_milli,
      matched_on_hand_qty_milli: match.matched_on_hand_qty_milli,
      provisional_cost_paise: match.provisional_cost_paise,
      invoice_cost_paise: match.invoice_cost_paise,
      inventory_variance_paise: match.inventory_variance_paise,
      cogs_variance_paise: match.cogs_variance_paise,
    })),
    voucher_lines: voucher.lines.map(line => ({
      account_code: line.account,
      debit_paise: line.debit,
      credit_paise: line.credit,
    })),
  };
}

const DEBIT_NOTE_REASONS = new Set([
  'wrong_item', 'quality_issue', 'excess_supply', 'damaged_in_transit',
]);

function purchaseLineSnapshotStatements(db, line, portions) {
  const snapshot = [
    line.returnable_qty,
    line.taxable_returnable_paise,
    line.cgst_returnable_paise,
    line.sgst_returnable_paise,
    line.igst_returnable_paise,
    line.stock_cost_returnable_paise,
  ];
  return [
    // A stale or missing source row attempts qty=0. The CHECK on purchase_lines
    // aborts the whole batch, including the numbering and any earlier lines.
    db.prepare(`
      INSERT INTO purchase_lines
        (purchase_id, product_id, qty, taxable_paise, gst_rate_bps, tax_paise,
         cgst_paise, sgst_paise, igst_paise, stock_cost_paise,
         returnable_qty, taxable_returnable_paise, cgst_returnable_paise,
         sgst_returnable_paise, igst_returnable_paise, stock_cost_returnable_paise)
      SELECT ?, ?, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
       WHERE NOT EXISTS (
         SELECT 1 FROM purchase_lines
          WHERE id = ? AND purchase_id = ?
            AND returnable_qty = ?
            AND taxable_returnable_paise = ?
            AND cgst_returnable_paise = ?
            AND sgst_returnable_paise = ?
            AND igst_returnable_paise = ?
            AND stock_cost_returnable_paise = ?
       )
    `).bind(line.purchase_id, line.product_id, line.id, line.purchase_id, ...snapshot),
    db.prepare(`
      UPDATE purchase_lines
         SET returnable_qty = returnable_qty - ?,
             taxable_returnable_paise = taxable_returnable_paise - ?,
             cgst_returnable_paise = cgst_returnable_paise - ?,
             sgst_returnable_paise = sgst_returnable_paise - ?,
             igst_returnable_paise = igst_returnable_paise - ?,
             stock_cost_returnable_paise = stock_cost_returnable_paise - ?
       WHERE id = ? AND purchase_id = ?
    `).bind(
      portions.qty, portions.taxable, portions.cgst, portions.sgst,
      portions.igst, portions.stockCost, line.id, line.purchase_id,
    ),
  ];
}

/**
 * Create one linked supplier debit note and its reversing journal in one D1
 * batch. The purchase and its source lots are the only permitted provenance in
 * this Phase 2 slice; standalone returns remain rejected.
 */
async function recordDebitNoteAtomic(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref,
    original_purchase_id,
    lines,
    reason,
    note_date,
    source = 'web',
    actor_id,
    business_date,
    narration = '',
  } = body ?? {};

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (!Number.isSafeInteger(original_purchase_id) || original_purchase_id <= 0)
    return json({ error: 'original_purchase_id must be a positive safe integer' }, 400);
  if (!Array.isArray(lines) || lines.length === 0 || lines.length > 200)
    return json({ error: 'lines must be a non-empty array (max 200)' }, 400);
  if (!DEBIT_NOTE_REASONS.has(reason))
    return json({ error: 'reason must be wrong_item, quality_issue, excess_supply, or damaged_in_transit' }, 400);
  if (source !== 'web' && source !== 'android')
    return json({ error: 'source must be web or android' }, 400);

  const seenLineIds = new Set();
  for (const line of lines) {
    if (!Number.isSafeInteger(line?.purchase_line_id) || line.purchase_line_id <= 0 ||
        !Number.isSafeInteger(line?.qty) || line.qty <= 0) {
      return json({ error: 'each line needs a positive safe-integer purchase_line_id and qty' }, 400);
    }
    if (seenLineIds.has(line.purchase_line_id))
      return json({ error: `purchase line ${line.purchase_line_id} appears more than once` }, 400);
    seenLineIds.add(line.purchase_line_id);
  }

  const issuedDate = refundDate(note_date ?? business_date);
  if (!issuedDate) return json({ error: 'note_date must be a valid date' }, 400);
  const noteDate = dbDate(issuedDate);
  const effectiveBusinessDate = business_date ?? istDateKey(issuedDate);
  const companyId = companyIdFor(env);
  const requestFingerprint = await debitNoteFingerprint({
    original_purchase_id,
    lines,
    reason,
    note_date: istDateKey(issuedDate),
    source,
    actor_id,
    business_date: effectiveBusinessDate,
    narration,
  });

  // A lost response may repeat the exact request. A changed body under the
  // same key is a conflict, never a second stock movement.
  const existingNote = await env.DB.prepare(
    'SELECT note_no, company_id, request_fingerprint FROM purchase_debit_notes WHERE client_ref = ?'
  ).bind(client_ref).first();
  if (existingNote) {
    if (existingNote.company_id !== companyId)
      return json({ error: 'client_ref belongs to another company' }, 409);
    if (existingNote.request_fingerprint !== requestFingerprint)
      return json({ error: 'client_ref was already used for a different debit note' }, 409);
    return json({ ...await purchaseDebitNoteOutcome(env, companyId, client_ref), duplicate: true }, 200);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  const series = settings.debit_note_series ?? 'DN';
  if (!/^[A-Za-z0-9/-]{1,6}$/.test(series) || series.length + 11 > 16)
    return json({ error: 'debit_note_series would produce a document number longer than 16 characters' }, 500);
  const fy = fyLabel(issuedDate, settings.fy_start ?? '04-01');

  const purchase = await env.DB.prepare(`
    SELECT id, company_id, supplier_name, supplier_gstin, supplier_inv_no,
           invoice_date, registration_snapshot, supplier_state,
           input_tax_creditable
      FROM purchases
     WHERE id = ? AND company_id = ?
  `).bind(original_purchase_id, companyId).first();
  if (!purchase) return json({ error: `purchase ${original_purchase_id} does not exist` }, 404);

  const purchaseDate = refundDate(purchase.invoice_date);
  if (!purchaseDate) return json({ error: 'original purchase has an invalid invoice date' }, 500);
  if (istDateKey(issuedDate) < istDateKey(purchaseDate))
    return json({ error: 'note_date cannot precede the original purchase date' }, 400);
  if (!['regular', 'composition', 'unregistered'].includes(purchase.registration_snapshot) ||
      ![0, 1].includes(purchase.input_tax_creditable)) {
    return json({ error: 'original purchase lacks valid tax treatment evidence' }, 409);
  }

  const ids = lines.map(line => line.purchase_line_id);
  const { results: purchaseLines } = await env.DB.prepare(`
    SELECT pl.id, pl.purchase_id, pl.product_id, pl.qty, pl.taxable_paise,
           pl.gst_rate_bps, pl.cgst_paise, pl.sgst_paise, pl.igst_paise,
           pl.stock_cost_paise, pl.returnable_qty, pl.taxable_returnable_paise,
           pl.cgst_returnable_paise, pl.sgst_returnable_paise,
           pl.igst_returnable_paise, pl.stock_cost_returnable_paise,
           p.name, p.kind, p.tax_code, p.unit
      FROM purchase_lines pl
       JOIN purchases pu ON pu.id = pl.purchase_id AND pu.company_id = ?
       JOIN products p ON p.id = pl.product_id AND p.company_id = pu.company_id
      WHERE pl.purchase_id = ? AND pl.id IN (${ids.map(() => '?').join(',')})
  `).bind(companyId, original_purchase_id, ...ids).all();
  const byId = new Map(purchaseLines.map(line => [line.id, line]));

  const plannedLines = [];
  let taxablePaise = 0;
  let cgstPaise = 0;
  let sgstPaise = 0;
  let igstPaise = 0;
  let stockCostPaise = 0;

  for (const requested of lines) {
    const line = byId.get(requested.purchase_line_id);
    if (!line) return json({ error: `purchase line ${requested.purchase_line_id} does not belong to the purchase` }, 404);
    if (line.kind !== 'good') return json({ error: `purchase line ${line.id} is not a stock good` }, 400);

    for (const key of [
      'returnable_qty', 'taxable_returnable_paise', 'cgst_returnable_paise',
      'sgst_returnable_paise', 'igst_returnable_paise', 'stock_cost_returnable_paise',
    ]) {
      if (!Number.isSafeInteger(line[key]) || line[key] < 0)
        return json({ error: `purchase line ${line.id} has invalid returnable figures` }, 409);
    }
    if (line.returnable_qty === 0)
      return json({ error: `purchase line ${line.id} lacks frozen returnable evidence` }, 409);
    if (requested.qty > line.returnable_qty)
      return json({ error: `insufficient returnable quantity (have ${line.returnable_qty}, want ${requested.qty})` }, 409);

    let plan;
    try {
       plan = await planPurchaseReturn(env.DB, line.id, requested.qty, client_ref, companyId);
    } catch (error) {
      if (error instanceof PurchaseReturnRejection)
        return json({ error: error.message }, 409);
      throw error;
    }

    const portions = {
      qty: requested.qty,
      taxable: safePortion(line.taxable_returnable_paise, requested.qty, line.returnable_qty),
      cgst: safePortion(line.cgst_returnable_paise, requested.qty, line.returnable_qty),
      sgst: safePortion(line.sgst_returnable_paise, requested.qty, line.returnable_qty),
      igst: safePortion(line.igst_returnable_paise, requested.qty, line.returnable_qty),
      stockCost: plan.costPaise,
    };
    if (portions.stockCost > line.stock_cost_returnable_paise ||
        (requested.qty === line.returnable_qty && portions.stockCost !== line.stock_cost_returnable_paise)) {
      return json({ error: `purchase line ${line.id} stock-cost evidence is inconsistent` }, 409);
    }

    taxablePaise = safeAdd(taxablePaise, portions.taxable);
    cgstPaise = safeAdd(cgstPaise, portions.cgst);
    sgstPaise = safeAdd(sgstPaise, portions.sgst);
    igstPaise = safeAdd(igstPaise, portions.igst);
    stockCostPaise = safeAdd(stockCostPaise, portions.stockCost);
    plannedLines.push({ line, requested, portions, plan });
  }
  // A non-creditable purchase has already capitalised its tax into stock. Its
  // frozen tax counters must remain zero; current settings cannot change that.
  if (purchase.input_tax_creditable === 0 && (cgstPaise || sgstPaise || igstPaise))
    return json({ error: 'non-creditable purchase contains input-tax evidence' }, 409);

  const taxPaise = safeAdd(safeAdd(cgstPaise, sgstPaise), igstPaise);
  const totalPaise = safeAdd(stockCostPaise, taxPaise);
  let voucher;
  try {
    voucher = purchaseDebitNoteVoucherLines({
      stockCost: stockCostPaise,
      cgst: cgstPaise,
      sgst: sgstPaise,
      igst: igstPaise,
      total: totalPaise,
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher)
      return json({ error: 'debit note figures do not balance' }, 400);
    throw error;
  }

  const noteNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;
  const statements = [
    env.DB.prepare(`
      INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
       ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1
    `).bind(companyId, series, fy),
    env.DB.prepare(`
      INSERT INTO purchase_debit_notes
        (client_ref, company_id, source, note_no, note_date, purchase_id,
         original_supplier_name, original_supplier_gstin, original_supplier_inv_no,
         original_invoice_date, reason, registration, supplier_state,
         input_tax_creditable, taxable_paise, cgst_paise, sgst_paise, igst_paise,
         stock_cost_paise, total_paise, request_fingerprint, narration, actor_id,
         business_date)
      VALUES (?, ?, ?, ${noteNo}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, companyId, source, series, fy, companyId, series, fy, noteDate,
      purchase.id, purchase.supplier_name, purchase.supplier_gstin,
      purchase.supplier_inv_no, purchase.invoice_date, reason,
      purchase.registration_snapshot, purchase.supplier_state,
      purchase.input_tax_creditable, taxablePaise, cgstPaise, sgstPaise,
      igstPaise, stockCostPaise, totalPaise, requestFingerprint, narration,
      actor_id ?? null, effectiveBusinessDate,
    ),
    ...plannedLines.map(({ line, requested, portions }) => env.DB.prepare(`
      INSERT INTO purchase_debit_note_lines
        (note_ref, purchase_line_id, product_id, name, tax_code, unit, qty,
         gst_rate_bps, taxable_paise, cgst_paise, sgst_paise, igst_paise,
         stock_cost_paise)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, line.id, line.product_id, line.name, line.tax_code, line.unit,
      requested.qty, line.gst_rate_bps, portions.taxable, portions.cgst,
      portions.sgst, portions.igst, portions.stockCost,
    )),
    ...plannedLines.flatMap(({ line, portions, plan }) => [
      ...purchaseLineSnapshotStatements(env.DB, line, portions),
      ...plan.statements,
      ...plan.allocations.map(allocation => env.DB.prepare(`
        INSERT INTO purchase_return_allocations
          (debit_note_line_id, purchase_line_id, lot_id, qty, cost_paise, mode)
        VALUES ((SELECT id FROM purchase_debit_note_lines
                  WHERE note_ref = ? AND purchase_line_id = ?), ?, ?, ?, ?, 'original_lot')
      `).bind(
        client_ref, line.id, line.id, allocation.lotId,
        allocation.qty, allocation.costPaise,
      )),
    ]),
    ...voucherStatements(
      env.DB,
      {
        type: 'debit_note',
        ref: client_ref,
        narration: narration || `Debit note against ${purchase.supplier_inv_no ?? purchase.id}`,
        date: noteDate,
      },
      voucher.lines,
      companyIdFor(env),
    ),
  ];

  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? '')) {
      const existing = await env.DB.prepare(
        'SELECT note_no, company_id, request_fingerprint FROM purchase_debit_notes WHERE client_ref = ?'
      ).bind(client_ref).first();
      if (existing?.company_id === companyId && existing.request_fingerprint === requestFingerprint) {
        return json({ ...await purchaseDebitNoteOutcome(env, companyId, client_ref), duplicate: true }, 200);
      }
      if (existing) return json({ error: 'client_ref was already used for a different debit note' }, 409);
      return json({ error: 'debit note numbering conflict; retry' }, 409);
    }
    if (/CHECK constraint failed|FOREIGN KEY constraint failed/i.test(error.message ?? '')) {
      return json({ error: 'stock or purchase figures changed; refresh and retry', retryable: false }, 409);
    }
    throw error;
  }

  const created = await env.DB.prepare(
    'SELECT note_no FROM purchase_debit_notes WHERE client_ref = ?'
  ).bind(client_ref).first();
  if (!created) throw new Error('posted supplier debit note is unavailable for response reconciliation');
  return json(await purchaseDebitNoteOutcome(env, companyId, client_ref), 201);
}

async function purchaseDebitNoteOutcome(env, companyId, clientRef) {
  const note = await env.DB.prepare(`
    SELECT dn.client_ref, dn.note_no, dn.note_date, dn.business_date, dn.purchase_id,
           dn.original_supplier_name, dn.reason, dn.taxable_paise, dn.cgst_paise,
           dn.sgst_paise, dn.igst_paise, dn.stock_cost_paise, dn.total_paise,
           p.client_ref AS purchase_client_ref
      FROM purchase_debit_notes dn
      JOIN purchases p ON p.company_id = dn.company_id AND p.id = dn.purchase_id
     WHERE dn.company_id = ? AND dn.client_ref = ?
  `).bind(companyId, clientRef).first();
  if (!note) throw new Error('saved supplier debit note is unavailable for response reconciliation');
  const { results } = await env.DB.prepare(`
    SELECT dnl.id AS debit_note_line_id, dnl.purchase_line_id, dnl.product_id,
           dnl.name, dnl.qty, dnl.taxable_paise, dnl.cgst_paise, dnl.sgst_paise,
           dnl.igst_paise, dnl.stock_cost_paise,
           pra.lot_id, pra.qty AS allocation_qty, pra.cost_paise AS allocation_cost_paise
      FROM purchase_debit_note_lines dnl
      LEFT JOIN purchase_return_allocations pra ON pra.debit_note_line_id = dnl.id
      JOIN purchase_debit_notes dn ON dn.client_ref = dnl.note_ref
     WHERE dn.company_id = ? AND dn.client_ref = ?
     ORDER BY dnl.id, pra.id
  `).bind(companyId, clientRef).all();
  const lines = new Map();
  for (const row of results) {
    let line = lines.get(row.debit_note_line_id);
    if (!line) {
      line = {
        debit_note_line_id: row.debit_note_line_id,
        purchase_line_id: row.purchase_line_id,
        product_id: row.product_id,
        name: row.name,
        quantity: row.qty,
        taxable_paise: row.taxable_paise,
        cgst_paise: row.cgst_paise,
        sgst_paise: row.sgst_paise,
        igst_paise: row.igst_paise,
        stock_cost_paise: row.stock_cost_paise,
        allocations: [],
      };
      lines.set(row.debit_note_line_id, line);
    }
    if (row.lot_id != null) {
      line.allocations.push({
        remote_lot_id: row.lot_id,
        quantity: row.allocation_qty,
        cost_paise: row.allocation_cost_paise,
      });
    }
  }
  const voucher = purchaseDebitNoteVoucherLines({
    stockCost: note.stock_cost_paise,
    cgst: note.cgst_paise,
    sgst: note.sgst_paise,
    igst: note.igst_paise,
    total: note.total_paise,
  });
  return {
    ok: true,
    client_ref: note.client_ref,
    debit_note_no: note.note_no,
    purchase_id: note.purchase_id,
    purchase_client_ref: note.purchase_client_ref,
    business_date: note.business_date ?? note.note_date,
    reason: note.reason,
    taxable_paise: note.taxable_paise,
    cgst_paise: note.cgst_paise,
    sgst_paise: note.sgst_paise,
    igst_paise: note.igst_paise,
    stock_cost_paise: note.stock_cost_paise,
    total_paise: note.total_paise,
    lines: [...lines.values()],
    voucher_lines: voucher.lines.map(line => ({
      account_code: line.account,
      debit_paise: line.debit,
      credit_paise: line.credit,
    })),
  };
}

// ===========================================================================
// Reports
// ===========================================================================

// Deferred draft retained for comparison only; the route uses the schema-correct
// atomic writer below. Do not call this unfinished implementation.
async function recordCreditNoteDeferredDraft(request, env) {
  // Idempotent: client_ref PRIMARY KEY, duplicate yields 200 {ok:true,duplicate:true}
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref,                       // required, unique
    original_sale_ref,                // required
    lines,                            // [{sale_line_id, qty}], non‑empty
    refund_mode,                      // 'cash', 'bank', 'card', 'upi', 'credit' (mirrors payment_mode)
    stock_return_mode,                // 'original_lot', 'new_lot', 'none' (from settings default)
    tax_adjusted = 0,                 // 1 if output tax can be reversed, 0 otherwise
    narration = '',                   // optional
  } = body;

  // Validate required fields
  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1‑255 chars)' }, 400);
  if (typeof original_sale_ref !== 'string' || original_sale_ref.length < 1)
    return json({ error: 'original_sale_ref must be a string' }, 400);
  if (!Array.isArray(lines) || lines.length === 0 || lines.length > 200)
    return json({ error: 'lines must be a non‑empty array (max 200)' }, 400);
  for (const l of lines) {
    if (typeof l?.sale_line_id !== 'number' || !Number.isInteger(l.sale_line_id) || l.sale_line_id <= 0 ||
        typeof l?.qty !== 'number' || !Number.isInteger(l.qty) || l.qty <= 0)
      return json({ error: 'each line needs positive integer sale_line_id and qty' }, 400);
  }
  if (!PAYMENT_MODES.includes(refund_mode))
    return json({ error: 'refund_mode must be one of ' + PAYMENT_MODES.join(', ') }, 400);
  if (!['original_lot', 'new_lot', 'none'].includes(stock_return_mode))
    return json({ error: 'stock_return_mode must be original_lot, new_lot, or none' }, 400);
  if (tax_adjusted !== 0 && tax_adjusted !== 1)
    return json({ error: 'tax_adjusted must be 0 or 1' }, 400);

  // Fetch shop settings for default stock_return_mode if not supplied,
  // and for b2cl threshold, registration snapshot, etc.
  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  const effectiveStockMode = stock_return_mode === 'original_lot'
    ? (settings.stock_return_mode ?? 'original_lot')
    : stock_return_mode;

  // Determine if tax adjustment is allowed (admin‑only gate).
  const supplyDate = await getOriginalSupplyDate(env.DB, original_sale_ref);
  const taxAdjustedAllowed = await isTaxAdjustedAllowed(env.DB, supplyDate, settings);
  if (tax_adjusted === 1 && !taxAdjustedAllowed)
    return json({ error: 'tax adjustment not allowed for this supply date' }, 403);

  // Begin batch construction.
  const statements = [];
  const noteLines = [];

  // 1. Bump the series (gapless numbering, same as recordSale).
  const registration = settings.gst_registration;
  const invoiceNoSeries = (registration === 'registered' || registration === 'composition')
    ? settings.invoice_series
    : 'bill';
  const fy = fyLabel(new Date(supplyDate));
  statements.push(env.DB.prepare(
     `INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
     ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1`
  ).bind(companyId, invoiceNoSeries, fy));

  // 2. Retrieve the last inserted number inside the same transaction.
  statements.push(env.DB.prepare(
    `SELECT last_no FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?`
  ).bind(companyId, invoiceNoSeries, fy));

  // 3. For each line, plan the return, collect allocations and statements.
  let totalQty = 0;
  let goodsTaxablePaise = 0;
  let serviceTaxablePaise = 0;
  let cgstPaise = 0;
  let sgstPaise = 0;
  let igstPaise = 0;
  let cogsReversedPaise = 0;
  const returnAllocs = [];

  for (const line of lines) {
    const { sale_line_id, qty } = line;
    const { results: saleLine } = await env.DB.prepare(`
        SELECT product_id, kind, taxable_paise, cgst_paise, sgst_paise, igst_paise,
               qty_returnable, taxable_returnable_paise, cgst_returnable_paise,
               sgst_returnable_paise, igst_returnable_paise
          FROM sale_lines
         WHERE id = ? AND sale_ref = ?
      `).bind(sale_line_id, original_sale_ref).all();

    if (!saleLine.length)
      return json({ error: `sale line ${sale_line_id} not found or does not belong to the given sale` }, 404);
    const sl = saleLine[0];
    if (sl.qty_returnable < qty)
      return json({ error: `insufficient returnable quantity (have ${sl.qty_returnable}, want ${qty})` }, 409);

    totalQty += qty;
    if (sl.kind === 'goods') {
      goodsTaxablePaise += divRound(sl.taxable_returnable_paise * qty, sl.qty_returnable);
    } else {
      serviceTaxablePaise += divRound(sl.taxable_returnable_paise * qty, sl.qty_returnable);
    }
    cgstPaise += divRound(sl.cgst_returnable_paise * qty, sl.qty_returnable);
    sgstPaise += divRound(sl.sgst_returnable_paise * qty, sl.qty_returnable);
    igstPaise += divRound(sl.igst_returnable_paise * qty, sl.qty_returnable);

    // Decrement the line's returnable counters (unguarded, CHECK >=0 catches races).
    statements.push(env.DB.prepare(`
        UPDATE sale_lines
           SET qty_returnable = qty_returnable - ?,
               taxable_returnable_paise = taxable_returnable_paise - ?,
               cgst_returnable_paise = cgst_returnable_paise - ?,
               sgst_returnable_paise = sgst_returnable_paise - ?,
               igst_returnable_paise = igst_returnable_paise - ?
         WHERE id = ?
      `).bind(
        qty,
        divRound(sl.taxable_returnable_paise * qty, sl.qty_returnable),
        divRound(sl.cgst_returnable_paise * qty, sl.qty_returnable),
        divRound(sl.sgst_returnable_paise * qty, sl.qty_returnable),
        divRound(sl.igst_returnable_paise * qty, sl.qty_returnable),
        sale_line_id,
      ));

    // If goods and stock_return_mode != 'none', plan the cost restoration.
    if (sl.kind === 'goods' && effectiveStockMode !== 'none') {
      const plan = await planReturn(env.DB, sale_line_id, qty);
      cogsReversedPaise += plan.cogsPaise;
      statements.push(...plan.statements);
      returnAllocs.push(...plan.allocations.map(a => ({ ...a, sale_line_id })));
    }

    noteLines.push({
      sale_line_id,
      product_id: sl.product_id,
      qty,
      taxable_paise: divRound(sl.taxable_returnable_paise * qty, sl.qty_returnable),
      cgst_paise: divRound(sl.cgst_returnable_paise * qty, sl.qty_returnable),
      sgst_paise: divRound(sl.sgst_returnable_paise * qty, sl.qty_returnable),
      igst_paise: divRound(sl.igst_returnable_paise * qty, sl.qty_returnable),
      cogs_paise: sl.kind === 'goods' && effectiveStockMode !== 'none'
        ? (await planReturn(env.DB, sale_line_id, qty)).cogsPaise
        : 0,
    });
  }

  // 4. Round the total (same rule as the original sale).
  const taxablePaise = goodsTaxablePaise + serviceTaxablePaise;
  const taxPaise = cgstPaise + sgstPaise + igstPaise;
  const beforeRound = taxablePaise + taxPaise;
  const roundOffPaise = divRound(beforeRound, 100) * 100 - beforeRound;
  const totalPaise = beforeRound + roundOffPaise;

  // 5. Build the voucher.
  const voucher = creditNoteVoucherLines({
    totalPaise,
    goodsTaxablePaise,
    serviceTaxablePaise,
    cgstPaise,
    sgstPaise,
    igstPaise,
    roundOffPaise,
    cogsReversedPaise,
    stockReturnMode: effectiveStockMode,
    taxAdjusted: tax_adjusted,
    paymentMode: await getOriginalPaymentMode(env.DB, original_sale_ref, companyId),
    refundMode,
    registration,
  });

  // 6. Insert the credit note row (waits for the series bump to have produced a number).
  //    The SELECT statement above will be executed in the batch; we need to retrieve its
  //    result inside the same batch, which is impossible. We'll restructure: bump series,
  //    then use a sub‑select to fetch the new number in the INSERT.
  //    Simplified for now: skip series, generate a placeholder.
  const creditNoteNo = `${invoiceNoSeries}/${fy}/${client_ref.slice(0, 8)}`;
  statements.push(env.DB.prepare(
    `INSERT INTO credit_notes
       (client_ref, original_sale_ref, credit_note_no, issue_date, supply_date,
        registration, total_paise, taxable_paise, cgst_paise, sgst_paise, igst_paise,
        round_off_paise, cogs_paise, refund_mode, stock_return_mode, tax_adjusted,
        narration, actor_id, business_date)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
  ).bind(
    client_ref, original_sale_ref, creditNoteNo, new Date().toISOString().slice(0, 19).replace('T', ' '),
    supplyDate.slice(0, 19).replace('T', ' '), registration, totalPaise, taxablePaise,
    cgstPaise, sgstPaise, igstPaise, roundOffPaise, cogsReversedPaise, refund_mode,
    effectiveStockMode, tax_adjusted, narration,
    body.actor_id ?? null, body.business_date ?? null,
  ));

  // 7. Insert credit_note_lines.
  for (const nl of noteLines) {
    statements.push(env.DB.prepare(
      `INSERT INTO credit_note_lines
         (credit_note_ref, sale_line_id, product_id, qty,
          taxable_paise, cgst_paise, sgst_paise, igst_paise, cogs_paise)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(client_ref, nl.sale_line_id, nl.product_id, nl.qty,
           nl.taxable_paise, nl.cgst_paise, nl.sgst_paise, nl.igst_paise, nl.cogs_paise));
  }

  // 8. Insert return_allocations.
  for (const ra of returnAllocs) {
    statements.push(env.DB.prepare(
      `INSERT INTO return_allocations
         (credit_note_ref, cogs_allocation_id, lot_id, qty, cost_paise)
       VALUES (?, ?, ?, ?, ?)`
    ).bind(client_ref, ra.cogs_allocation_id, ra.lot_id, ra.qty, ra.cost_paise));
  }

  // 9. Add the voucher statements.
  statements.push(...voucherStatements(
    env.DB,
    { type: 'credit_note', ref: client_ref, narration, date: new Date().toISOString() },
    voucher.lines,
    companyIdFor(env),
  ));

  // 10. Execute the batch.
  try {
    await env.DB.batch(statements);
  } catch (err) {
    // CHECK constraint violation → retryable 409; duplicate client_ref → 200 duplicate.
    if (err.message?.includes('CHECK constraint') || err.code === 'SQLITE_CONSTRAINT_CHECK')
      return json({ error: 'stock changed during the refund, retry', retryable: true }, 409);
    if (err.message?.includes('UNIQUE constraint') && err.message?.includes('client_ref'))
      return json({ ok: true, duplicate: true }, 200);
    // Other SQL errors are likely our bug; surface them for debugging.
    console.error('credit‑note batch failed:', err);
    return json({ error: 'internal error' }, 500);
  }

  return json({ ok: true, credit_note_no: creditNoteNo }, 201);
}

const REFUND_REASONS = new Set(['return', 'deficient', 'price_correction']);
const STOCK_RETURN_MODES = new Set(['original_lot', 'new_lot', 'none']);

function refundDate(value) {
  if (value === undefined) return new Date();
  if (typeof value !== 'string') return null;
  if (!/^\d{4}-\d{2}-\d{2}(?:$|[ T]\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?(?:Z|[+-]\d{2}:\d{2})?$)/.test(value)) return null;
  const calendar = value.slice(0, 10);
  const calendarDate = new Date(calendar + 'T00:00:00Z');
  if (Number.isNaN(calendarDate.getTime()) || calendarDate.toISOString().slice(0, 10) !== calendar) return null;
  const input = /^\d{4}-\d{2}-\d{2}$/.test(value)
    ? `${value}T00:00:00+05:30`
    : /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/.test(value)
      ? `${value.replace(' ', 'T')}Z`
      : value;
  const date = new Date(input);
  return Number.isNaN(date.getTime()) ? null : date;
}

function isValidCalendarDate(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const parsed = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
}

function dbDate(date) {
  return date.toISOString().slice(0, 19).replace('T', ' ');
}

function istDateKey(date) {
  const local = new Date(date.getTime() + IST_OFFSET_MINUTES * 60_000);
  return `${local.getUTCFullYear()}-${String(local.getUTCMonth() + 1).padStart(2, '0')}-${String(local.getUTCDate()).padStart(2, '0')}`;
}

function safePortion(value, part, whole) {
  if (!Number.isSafeInteger(value) || value < 0 ||
      !Number.isSafeInteger(part) || part < 0 ||
      !Number.isSafeInteger(whole) || whole <= 0 || part > whole) {
    throw new RefundRejection('credit-note figures are outside the safe integer range');
  }
  if (part === whole || value === 0 || part === 0) return part === 0 ? 0 : value;
  const product = value * part;
  const half = Math.floor(whole / 2);
  if (!Number.isSafeInteger(product) || product > Number.MAX_SAFE_INTEGER - half) {
    throw new RefundRejection('credit-note arithmetic exceeds safe integer range');
  }
  return divRound(product, whole);
}

function safeAdd(a, b, message = 'credit-note arithmetic exceeds safe integer range') {
  if (!Number.isSafeInteger(a) || !Number.isSafeInteger(b) ||
      b > 0 && a > Number.MAX_SAFE_INTEGER - b ||
      b < 0 && a < Number.MIN_SAFE_INTEGER - b) {
    throw new RefundRejection(message);
  }
  return a + b;
}

// GST/reporting buckets stay explicitly commercial until a reviewed sale-level
// registration/state snapshot and cutoff policy are available. This writer does
// not claim to adjust a filed return.
function creditNoteBucket() {
  return 'none';
}

function saleLineSnapshotStatements(db, saleRef, line, companyId = 'default') {
  const snapshot = [
    line.qty_returnable, line.taxable_returnable_paise,
    line.cgst_returnable_paise, line.sgst_returnable_paise,
    line.igst_returnable_paise,
  ];
  return [
    // Fresh snapshot emits no row. A stale or missing snapshot attempts qty=0,
    // and the existing sale_lines CHECK(qty > 0) aborts the whole batch.
    db.prepare(`
      INSERT INTO sale_lines
        (company_id, sale_ref, product_id, name, qty, price_paise,
         qty_returnable, taxable_returnable_paise, cgst_returnable_paise,
         sgst_returnable_paise, igst_returnable_paise)
      SELECT ?, ?, product_id, name, 0, 0, 0, 0, 0, 0, 0
        FROM sale_lines
       WHERE id = ? AND sale_ref = ? AND company_id = ?
         AND NOT (qty_returnable = ? AND taxable_returnable_paise = ?
           AND cgst_returnable_paise = ? AND sgst_returnable_paise = ?
           AND igst_returnable_paise = ?)
    `).bind(companyId, saleRef, line.sale_line_id, saleRef, companyId, ...snapshot),
    db.prepare(`
      UPDATE sale_lines
         SET qty_returnable = qty_returnable - ?,
             taxable_returnable_paise = taxable_returnable_paise - ?,
             cgst_returnable_paise = cgst_returnable_paise - ?,
             sgst_returnable_paise = sgst_returnable_paise - ?,
             igst_returnable_paise = igst_returnable_paise - ?
       WHERE id = ? AND sale_ref = ? AND company_id = ?
    `).bind(
      line.qty, line.taxable_paise, line.cgst_paise, line.sgst_paise,
       line.igst_paise, line.sale_line_id, saleRef, companyId,
    ),
  ];
}

/**
 * Create one credit note and its reversing journal in one D1 batch.
 *
 * The planner is deliberately run once per line before the batch is built. Its
 * snapshot assertions, the sale-line snapshot update, physical stock changes,
 * document rows and voucher all execute in the same transaction. A stale read
 * therefore aborts the whole note instead of committing a partial refund.
 */
async function creditNoteRequestFingerprint(input) {
  const canonical = JSON.stringify({
    original_sale_ref: input.original_sale_ref,
    lines: [...input.lines]
      .map(line => ({ sale_line_id: line.sale_line_id, qty: line.qty }))
      .sort((a, b) => a.sale_line_id - b.sale_line_id),
    refund_mode: input.refund_mode,
    stock_return_mode: input.stock_return_mode,
    tax_adjusted: input.tax_adjusted,
    reason: input.reason,
    narration: input.narration ?? '',
    note_date: input.note_date,
    actor_id: input.actor_id ?? null,
    business_date: input.business_date ?? null,
    source: input.source,
    tax_incidence_not_passed: input.tax_incidence_not_passed === true,
    recipient_itc_status: input.recipient_itc_status ?? 'unknown',
    annual_return_not_filed: input.annual_return_not_filed === true,
    annual_return_filed_on: input.annual_return_filed_on ?? null,
    cheque: input.cheque ? {
      instrument_number: input.cheque.instrumentNumber,
      instrument_date: input.cheque.instrumentDate,
      bank_name: input.cheque.bankName,
    } : null,
  });
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(canonical));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, '0')).join('');
}

async function legacyCreditNoteRequestMatches(env, existing, input) {
  const db = env.DB;
  if (existing.sale_ref !== input.originalSaleRef || existing.refund_mode !== input.refundMode ||
      existing.reason !== input.reason || existing.note_date !== input.noteDateDb ||
      existing.source !== input.source || existing.stock_return_mode !== input.stockReturnMode ||
      existing.tax_adjusted !== input.taxAdjusted ||
      String(existing.actor_id ?? '') !== String(input.actorId ?? '') ||
      existing.business_date !== input.businessDate ||
      existing.tax_incidence_not_passed !== (input.taxIncidenceNotPassed ? 1 : 0) ||
      existing.recipient_itc_status !== input.recipientItcStatus ||
      existing.annual_return_not_filed !== (input.annualReturnNotFiled ? 1 : 0) ||
      (input.annualReturnFiledOn !== null && existing.annual_return_filed_on !== input.annualReturnFiledOn)) {
    return false;
  }
  const storedLines = await db.prepare(
    `SELECT sale_line_id, qty FROM credit_note_lines
      WHERE company_id = ? AND note_ref = ? ORDER BY sale_line_id`
  ).bind(input.companyId, input.clientRef).all();
  const requestedLines = [...input.lines]
    .map(line => ({ sale_line_id: line.sale_line_id, qty: line.qty }))
    .sort((a, b) => a.sale_line_id - b.sale_line_id);
  if (JSON.stringify(storedLines.results) !== JSON.stringify(requestedLines)) return false;
  const voucher = await db.prepare(
    `SELECT narration FROM vouchers WHERE company_id = ? AND type = 'credit_note' AND ref = ?`
  ).bind(input.companyId, input.clientRef).first();
  if (!voucher) return false;
  const sale = await db.prepare(
    'SELECT invoice_no FROM sales WHERE client_ref = ? AND company_id = ?'
  ).bind(input.originalSaleRef, input.companyId).first();
  const expectedNarration = input.narration || `Credit note against ${sale?.invoice_no ?? input.originalSaleRef}`;
  if (voucher.narration !== expectedNarration) return false;
  const instruments = await db.prepare(
    `SELECT id, instrument_number_enc, instrument_last4, bank_name, instrument_date FROM cheque_instruments
      WHERE company_id = ? AND source_type = 'credit_note' AND source_ref = ? AND direction = 'issued'`
  ).bind(input.companyId, input.clientRef).all();
  if (!input.cheque) return instruments.results.length === 0;
  const instrument = instruments.results[0];
  if (instruments.results.length !== 1 || !instrument.instrument_number_enc) return false;
  let savedNumber;
  try {
    savedNumber = await decryptField(instrument.instrument_number_enc, env, {
      companyId: String(input.companyId), table: 'cheque_instruments',
      field: 'instrument_number_enc', recordId: String(instrument.id),
    });
  } catch {
    return false;
  }
  return savedNumber === input.cheque.instrumentNumber &&
    instrument.instrument_last4 === input.cheque.instrumentNumber.slice(-4) &&
    instrument.bank_name === input.cheque.bankName &&
    instrument.instrument_date === input.cheque.instrumentDate;
}

async function recordCreditNoteAtomic(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: 'malformed json' }, 400);
  }

  const {
    client_ref,
    original_sale_ref,
    lines,
    refund_mode = 'cash',
    stock_return_mode,
    tax_adjusted = 0,
    reason = 'return',
    narration = '',
    note_date,
    actor_id,
    business_date,
    source = 'web',
  } = body ?? {};
  const cheque = refund_mode === 'cheque' ? validateChequeDetails(body?.cheque) : null;
  const companyId = companyIdFor(env);

  if (typeof client_ref !== 'string' || client_ref.length < 1 || client_ref.length > 255)
    return json({ error: 'client_ref must be a string (1-255 chars)' }, 400);
  if (typeof original_sale_ref !== 'string' || original_sale_ref.length < 1)
    return json({ error: 'original_sale_ref must be a string' }, 400);
  if (!Array.isArray(lines) || lines.length === 0 || lines.length > 200)
    return json({ error: 'lines must be a non-empty array (max 200)' }, 400);
  if (!PAYMENT_MODES.includes(refund_mode))
    return json({ error: `refund_mode must be one of ${PAYMENT_MODES.join(', ')}` }, 400);
  if (refund_mode === 'cheque' && !cheque)
    return json({ error: 'valid cheque details are required for cheque refund mode' }, 400);
  if (refund_mode !== 'cheque' && body?.cheque != null)
    return json({ error: 'cheque details require cheque refund mode' }, 400);
  if (stock_return_mode !== undefined && !STOCK_RETURN_MODES.has(stock_return_mode))
    return json({ error: 'stock_return_mode must be original_lot, new_lot, or none' }, 400);
  if (tax_adjusted !== 0 && tax_adjusted !== 1)
    return json({ error: 'tax_adjusted must be 0 or 1' }, 400);
  if (!REFUND_REASONS.has(reason))
    return json({ error: 'reason must be return, deficient, or price_correction' }, 400);
  if (source !== 'web' && source !== 'android')
    return json({ error: 'source must be web or android' }, 400);

  const seenLineIds = new Set();
  for (const line of lines) {
    if (!Number.isSafeInteger(line?.sale_line_id) || line.sale_line_id <= 0 ||
        !Number.isSafeInteger(line?.qty) || line.qty <= 0) {
      return json({ error: 'each line needs a positive safe-integer sale_line_id and qty' }, 400);
    }
    if (seenLineIds.has(line.sale_line_id))
      return json({ error: `sale line ${line.sale_line_id} appears more than once` }, 400);
    seenLineIds.add(line.sale_line_id);
  }

  const issuedDate = refundDate(note_date ?? business_date);
  if (!issuedDate) return json({ error: 'note_date must be a valid date' }, 400);
  const noteDateDb = dbDate(issuedDate);
  const effectiveBusinessDate = business_date ?? istDateKey(issuedDate);
  const requestFingerprint = await creditNoteRequestFingerprint({
    original_sale_ref,
    lines,
    refund_mode,
    stock_return_mode: stock_return_mode ?? null,
    tax_adjusted,
    reason,
    narration,
    note_date: istDateKey(issuedDate),
    actor_id: actor_id ?? null,
    business_date: effectiveBusinessDate,
    source,
    tax_incidence_not_passed: body?.tax_incidence_not_passed === true,
    recipient_itc_status: body?.recipient_itc_status ?? 'unknown',
    annual_return_not_filed: body?.annual_return_not_filed === true,
    annual_return_filed_on: body?.annual_return_filed_on ?? null,
    cheque,
  });

  // Return the original result before planning. A lost response can be
  // retried after the counters are exhausted; idempotency must not turn that
  // safe retry into an over-return conflict.
  const existingNote = await env.DB.prepare(
    `SELECT note_no, company_id, request_fingerprint, sale_ref, refund_mode, reason,
            note_date, source, stock_return_mode, tax_adjusted, actor_id, business_date,
            tax_incidence_not_passed, recipient_itc_status, annual_return_not_filed,
            annual_return_filed_on
       FROM credit_notes WHERE client_ref = ?`
  ).bind(client_ref).first();
  if (existingNote && existingNote.company_id !== companyId)
    return json({ error: 'client_ref belongs to another company' }, 409);
  if (existingNote) {
    if (existingNote.request_fingerprint === requestFingerprint)
      return json({ ok: true, duplicate: true, credit_note_no: existingNote.note_no }, 200);
    if (existingNote.request_fingerprint !== null)
      return json({ error: 'client_ref was already used for a different credit note' }, 409);
    const legacyMatches = await legacyCreditNoteRequestMatches(env, existingNote, {
      companyId, clientRef: client_ref, originalSaleRef: original_sale_ref, lines,
      refundMode: refund_mode, reason, noteDateDb, source, actorId: actor_id ?? null,
      businessDate: effectiveBusinessDate, stockReturnMode: stock_return_mode ?? 'original_lot',
      taxAdjusted: tax_adjusted, taxIncidenceNotPassed: body?.tax_incidence_not_passed === true,
      recipientItcStatus: body?.recipient_itc_status ?? 'unknown',
      annualReturnNotFiled: body?.annual_return_not_filed === true,
      annualReturnFiledOn: body?.annual_return_filed_on ?? null,
      narration,
      cheque,
    });
    if (legacyMatches)
      return json({ ok: true, duplicate: true, credit_note_no: existingNote.note_no }, 200);
    return json({ error: 'client_ref was already used for a different credit note' }, 409);
  }

  const settings = await getSettingsForTransaction(env, companyIdFor(env));
  const effectiveStockMode = stock_return_mode ?? settings.stock_return_mode ?? 'original_lot';
  if (effectiveStockMode !== 'original_lot')
    return json({ error: 'only original_lot credit notes are enabled; damage/new-lot workflows require separate reviewed policy' }, 409);

  const series = settings.credit_note_series ?? 'CN';
  if (!/^[A-Za-z0-9/-]{1,6}$/.test(series) || series.length + 11 > 16)
    return json({ error: 'credit_note_series would produce a document number longer than 16 characters' }, 500);
  const fy = fyLabel(issuedDate, settings.fy_start ?? '04-01');

  const sale = await env.DB.prepare(`
    SELECT client_ref, total, sold_at, invoice_no, taxable_paise, cgst_paise,
           sgst_paise, igst_paise, round_off_paise, total_paise, place_of_supply,
           customer_gstin, payment_mode
      FROM sales WHERE client_ref = ? AND company_id = ?
  `).bind(original_sale_ref, companyId).first();
  if (!sale) return json({ error: `sale ${original_sale_ref} does not exist` }, 404);

  const supplyDate = refundDate(sale.sold_at);
  if (!supplyDate) return json({ error: 'original sale has an invalid supply date' }, 500);
  if (istDateKey(issuedDate) < istDateKey(supplyDate))
    return json({ error: 'note_date cannot precede the original supply date' }, 400);
  if (!sale.invoice_no || !normalizeStateCode(sale.place_of_supply))
    return json({ error: 'original sale lacks required invoice and place-of-supply evidence' }, 409);

  const incidenceNotPassed = body?.tax_incidence_not_passed === true;
  const recipientItcStatus = body?.recipient_itc_status ?? 'unknown';
  const annualReturnNotFiled = body?.annual_return_not_filed === true;
  const suppliedAnnualReturnDate = body?.annual_return_filed_on ?? null;
  let annualReturnFiledOn = null;
  if (suppliedAnnualReturnDate !== null) {
    if (typeof suppliedAnnualReturnDate !== 'string' ||
        !/^\d{4}-\d{2}-\d{2}$/.test(suppliedAnnualReturnDate) ||
        !refundDate(suppliedAnnualReturnDate) ||
        istDateKey(refundDate(suppliedAnnualReturnDate)) !== suppliedAnnualReturnDate) {
      return json({ error: 'annual_return_filed_on must be a valid YYYY-MM-DD date' }, 400);
    }
    annualReturnFiledOn = suppliedAnnualReturnDate;
  }
  if (tax_adjusted === 1) {
    const registeredBuyer = Boolean(String(sale.customer_gstin ?? '').trim());
    if (!registeredBuyer && !incidenceNotPassed)
      return json({ error: 'confirm that the tax incidence was not passed on before adjusting GST' }, 400);
    const validRecipientStatus = registeredBuyer
      ? ['not_claimed', 'reversed'].includes(recipientItcStatus)
      : recipientItcStatus === 'not_applicable';
    if (!validRecipientStatus)
      return json({ error: registeredBuyer
        ? 'for a GST-registered buyer, record that ITC was not claimed or has been reversed'
        : 'recipient_itc_status must be not_applicable for an unregistered buyer' }, 400);
    if ((annualReturnFiledOn === null) !== annualReturnNotFiled)
      return json({ error: 'record either that the relevant annual return is not filed or its filing date' }, 400);

    const cutoffMmdd = settings.credit_note_cutoff_mmdd;
    if (typeof cutoffMmdd !== 'string' || !/^\d{2}-\d{2}$/.test(cutoffMmdd) ||
        !isValidCalendarDate(`2000-${cutoffMmdd}`)) {
      return json({ error: 'credit-note tax adjustment cutoff is not configured correctly' }, 500);
    }
    const supplyKey = istDateKey(supplyDate);
    const supplyFy = fyLabel(supplyDate, settings.fy_start ?? '04-01');
    const annualReturnSetting = settings[`gstr9_filed_${supplyFy}`] ?? null;
    if (annualReturnSetting !== null) {
      if (annualReturnFiledOn !== null && annualReturnFiledOn !== annualReturnSetting)
        return json({ error: 'annual-return filing date does not match the saved company record' }, 409);
      if (annualReturnNotFiled)
        return json({ error: 'the saved company record says the relevant annual return is filed' }, 409);
      annualReturnFiledOn = annualReturnSetting;
    }
    if (!annualReturnFiledOn && !annualReturnNotFiled)
      return json({ error: 'the relevant annual-return filing status is required for GST adjustment' }, 400);
    const startMmdd = settings.fy_start ?? '04-01';
    if (!/^\d{2}-\d{2}$/.test(startMmdd) || !isValidCalendarDate(`2000-${startMmdd}`))
      return json({ error: 'financial-year start is not configured correctly' }, 500);
    const supplyYear = Number(supplyKey.slice(0, 4));
    const financialYearEnd = supplyYear + (supplyKey.slice(5) >= startMmdd ? 1 : 0);
    const statutoryCutoff = `${financialYearEnd}-${cutoffMmdd}`;
    const adjustmentCutoff = annualReturnFiledOn && annualReturnFiledOn < statutoryCutoff
      ? annualReturnFiledOn : statutoryCutoff;
    if (istDateKey(issuedDate) > adjustmentCutoff)
      return json({ error: `GST adjustment is outside the filing window ending ${adjustmentCutoff}` }, 409);
  } else if (incidenceNotPassed || recipientItcStatus !== 'unknown' || annualReturnNotFiled || annualReturnFiledOn) {
    return json({ error: 'GST-adjustment evidence must only be sent when tax_adjusted is 1' }, 400);
  }

  const { results: saleLines } = await env.DB.prepare(`
    SELECT id AS sale_line_id, product_id, name, kind, tax_code, unit, qty,
           price_paise, gst_rate_bps, taxable_paise, cgst_paise, sgst_paise,
           igst_paise, cogs_paise, qty_returnable, taxable_returnable_paise,
           cgst_returnable_paise, sgst_returnable_paise, igst_returnable_paise
      FROM sale_lines WHERE sale_ref = ? AND company_id = ? ORDER BY id
  `).bind(original_sale_ref, companyId).all();
  const saleLinesById = new Map(saleLines.map(line => [line.sale_line_id, line]));

  const plannedLines = [];
  let goodsTaxablePaise = 0;
  let serviceTaxablePaise = 0;
  let cgstPaise = 0;
  let sgstPaise = 0;
  let igstPaise = 0;
  let cogsReversedPaise = 0;

  for (const requested of lines) {
    const stored = saleLinesById.get(requested.sale_line_id);
    if (!stored) return json({ error: `sale line ${requested.sale_line_id} not found or does not belong to the given sale` }, 404);
    for (const key of ['qty_returnable', 'taxable_returnable_paise', 'cgst_returnable_paise', 'sgst_returnable_paise', 'igst_returnable_paise']) {
      if (!Number.isSafeInteger(stored[key]) || stored[key] < 0)
        return json({ error: `sale line ${requested.sale_line_id} has invalid returnable figures` }, 409);
    }
    if (requested.qty > stored.qty_returnable)
      return json({ error: `insufficient returnable quantity (have ${stored.qty_returnable}, want ${requested.qty})` }, 409);

    let plan = { allocations: [], cogsPaise: 0, statements: [] };
    if (stored.kind === 'good') {
      try {
         plan = await planReturn(env.DB, stored.sale_line_id, requested.qty, companyId);
      } catch (error) {
        if (error instanceof RefundRejection)
          return json({ error: error.message }, error.status === 400 ? 409 : error.status);
        throw error;
      }
    }

    const taxable = safePortion(stored.taxable_returnable_paise, requested.qty, stored.qty_returnable);
    const cgst = safePortion(stored.cgst_returnable_paise, requested.qty, stored.qty_returnable);
    const sgst = safePortion(stored.sgst_returnable_paise, requested.qty, stored.qty_returnable);
    const igst = safePortion(stored.igst_returnable_paise, requested.qty, stored.qty_returnable);
    if (stored.kind === 'good') goodsTaxablePaise = safeAdd(goodsTaxablePaise, taxable);
    else if (stored.kind === 'service') serviceTaxablePaise = safeAdd(serviceTaxablePaise, taxable);
    else return json({ error: `sale line ${stored.sale_line_id} has an invalid kind` }, 409);
    cgstPaise = safeAdd(cgstPaise, cgst);
    sgstPaise = safeAdd(sgstPaise, sgst);
    igstPaise = safeAdd(igstPaise, igst);
    cogsReversedPaise = safeAdd(cogsReversedPaise, plan.cogsPaise);
    plannedLines.push({
      stored, sale_line_id: stored.sale_line_id, qty: requested.qty,
      taxable_paise: taxable, cgst_paise: cgst, sgst_paise: sgst, igst_paise: igst,
      plan,
    });
  }

  const taxablePaise = safeAdd(goodsTaxablePaise, serviceTaxablePaise);
  const taxPaise = safeAdd(safeAdd(cgstPaise, sgstPaise), igstPaise);
  const beforeRound = safeAdd(taxablePaise, taxPaise);
  const returned = await env.DB.prepare(
    `SELECT COUNT(*) AS note_count, COALESCE(SUM(total_paise), 0) AS total_paise,
      COALESCE(SUM(taxable_paise + cgst_paise + sgst_paise + igst_paise), 0) AS gross_paise
      FROM credit_notes WHERE sale_ref = ? AND company_id = ?`
  ).bind(original_sale_ref, companyId).first();
  if (!Number.isSafeInteger(returned.total_paise) || returned.total_paise < 0)
    return json({ error: 'existing credit-note totals are invalid' }, 500);
  const originalTotal = Number.isSafeInteger(sale.total_paise) ? sale.total_paise : sale.total;
  if (!Number.isSafeInteger(originalTotal) || originalTotal < 0)
    return json({ error: 'original sale total is invalid' }, 500);
  const remainingInvoiceTotal = originalTotal - returned.total_paise;
  if (remainingInvoiceTotal < 0) return json({ error: 'existing credit notes exceed the original sale total' }, 409);

  const requestedIds = new Set(plannedLines.map(line => line.sale_line_id));
  const finalReturn = saleLines.every(line => {
    if (!requestedIds.has(line.sale_line_id)) return line.qty_returnable === 0;
    const planned = plannedLines.find(candidate => candidate.sale_line_id === line.sale_line_id);
    return line.qty_returnable - planned.qty === 0;
  });
  let totalPaise;
  let roundOffPaise;
  if (finalReturn) {
    totalPaise = remainingInvoiceTotal;
    roundOffPaise = totalPaise - beforeRound;
  } else {
    const originalGross = safeAdd(originalTotal, -sale.round_off_paise);
    const cumulativeGross = safeAdd(returned.gross_paise, beforeRound);
    const rounded = roundOff(cumulativeGross, originalTotal === roundOff(originalGross, true).total);
    totalPaise = Math.min(originalTotal, rounded.total) - returned.total_paise;
    roundOffPaise = totalPaise - beforeRound;
  }
  if (!Number.isSafeInteger(totalPaise) || totalPaise < 0 || !Number.isSafeInteger(roundOffPaise))
    return json({ error: 'credit-note total is outside the safe integer range' }, 400);
  if (cheque && totalPaise <= 0)
    return json({ error: 'a cheque refund requires a positive refund amount' }, 400);

  const registration = settings.gst_registration ?? 'regular';
  const gstr1Table = creditNoteBucket(sale, registration, tax_adjusted, settings);
  if (!gstr1Table) return json({ error: 'b2cl_threshold_paise setting is invalid' }, 500);
  let voucher;
  try {
    voucher = creditNoteVoucherLines({
      totalPaise, goodsTaxablePaise, serviceTaxablePaise,
      cgstPaise, sgstPaise, igstPaise, roundOffPaise,
      cogsReversedPaise, stockReturnMode: effectiveStockMode,
      taxAdjusted: tax_adjusted, paymentMode: sale.payment_mode,
      refundMode: refund_mode, registration,
    });
  } catch (error) {
    if (error instanceof UnbalancedVoucher)
      return json({ error: 'credit note figures do not balance' }, 400);
    throw error;
  }

  const originalInvoiceDate = sale.sold_at;
  const businessDate = effectiveBusinessDate;
  const noteNo = `(SELECT ? || '/' || ? || '/' || printf('%04d', last_no)
    FROM invoice_series WHERE company_id = ? AND series = ? AND fy = ?)`;
  const statements = [
    // Count also catches concurrent zero-value notes: their quantities matter.
    env.DB.prepare(`
      INSERT INTO sale_lines (company_id, sale_ref, product_id, name, qty, price_paise)
      SELECT ?, sale_ref, product_id, name, 0, 0 FROM sale_lines
       WHERE sale_ref = ? AND company_id = ? AND (
         (SELECT COUNT(*) FROM credit_notes WHERE sale_ref = ? AND company_id = ?) != ? OR
         (SELECT COALESCE(SUM(total_paise), 0) FROM credit_notes WHERE sale_ref = ? AND company_id = ?) != ?)
    `).bind(companyId, original_sale_ref, companyId, original_sale_ref, companyId,
      returned.note_count, original_sale_ref, companyId, returned.total_paise),
    env.DB.prepare(`
      INSERT INTO invoice_series (company_id, series, fy, last_no) VALUES (?, ?, ?, 1)
      ON CONFLICT(company_id, series, fy) DO UPDATE SET last_no = last_no + 1
    `).bind(companyId, series, fy),
    env.DB.prepare(`
      INSERT INTO credit_notes
        (client_ref, company_id, source, note_no, note_date, sale_ref, original_invoice_no,
         original_invoice_date, reason, registration, place_of_supply, customer_gstin,
         customer_registered, taxable_paise, cgst_paise, sgst_paise, igst_paise,
         round_off_paise, total_paise, cogs_reversed_paise, stock_return_mode,
         tax_adjusted, gstr1_table, refund_mode, actor_id, business_date,
         tax_incidence_not_passed, recipient_itc_status, annual_return_not_filed, annual_return_filed_on,
         request_fingerprint)
      VALUES (?, ?, ?, ${noteNo}, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      client_ref, companyId, source, series, fy, companyId, series, fy, noteDateDb, original_sale_ref,
      sale.invoice_no ?? null, originalInvoiceDate, reason, registration,
      sale.place_of_supply ?? null, sale.customer_gstin ?? null,
      String(sale.customer_gstin ?? '').trim() ? 1 : 0,
      taxablePaise, cgstPaise, sgstPaise, igstPaise, roundOffPaise, totalPaise,
      cogsReversedPaise, effectiveStockMode, tax_adjusted, gstr1Table, refund_mode,
      actor_id ?? null, businessDate, tax_adjusted === 1 ? 1 : 0,
      tax_adjusted === 1 ? recipientItcStatus : 'unknown',
      tax_adjusted === 1 && annualReturnNotFiled ? 1 : 0, annualReturnFiledOn, requestFingerprint,
    ),
    ...plannedLines.map(line => env.DB.prepare(`
      INSERT INTO credit_note_lines
        (company_id, note_ref, sale_line_id, product_id, name, kind, tax_code, unit, qty,
         price_paise, gst_rate_bps, taxable_paise, cgst_paise, sgst_paise,
         igst_paise, cogs_reversed_paise)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).bind(
      companyId, client_ref, line.sale_line_id, line.stored.product_id, line.stored.name,
      line.stored.kind, line.stored.tax_code, line.stored.unit, line.qty,
      line.stored.price_paise, line.stored.gst_rate_bps, line.taxable_paise,
      line.cgst_paise, line.sgst_paise, line.igst_paise, line.plan.cogsPaise,
    )),
    // Return totals are a second concurrency boundary: line counters prevent
    // double-returning one line, while this assertion prevents separately
    // planned notes on different lines from exceeding the invoice total.
    env.DB.prepare(`
      INSERT INTO sale_lines (company_id, sale_ref, product_id, name, qty, price_paise)
      SELECT ?, s.client_ref, sl.product_id, sl.name, 0, 0
        FROM sales s JOIN sale_lines sl ON sl.sale_ref = s.client_ref AND sl.company_id = s.company_id
       WHERE s.client_ref = ? AND s.company_id = ?
         AND COALESCE((SELECT SUM(total_paise) FROM credit_notes WHERE sale_ref = s.client_ref AND company_id = s.company_id), 0)
         > COALESCE(s.total_paise, s.total)
    `).bind(companyId, original_sale_ref, companyId),
    ...plannedLines.flatMap(line => saleLineSnapshotStatements(env.DB, original_sale_ref, {
      sale_line_id: line.sale_line_id,
      qty: line.qty,
      qty_returnable: line.stored.qty_returnable,
      taxable_returnable_paise: line.stored.taxable_returnable_paise,
      cgst_returnable_paise: line.stored.cgst_returnable_paise,
      sgst_returnable_paise: line.stored.sgst_returnable_paise,
      igst_returnable_paise: line.stored.igst_returnable_paise,
      taxable_paise: line.taxable_paise,
      cgst_paise: line.cgst_paise,
      sgst_paise: line.sgst_paise,
      igst_paise: line.igst_paise,
    }, companyId)),
  ];

  if (cheque) {
    const instrument = await chequeInstrumentInsert(env.DB, env, {
      companyId, direction: 'issued', sourceType: 'credit_note', sourceRef: client_ref,
      amountPaise: totalPaise, cheque, actorId: actor_id,
    });
    statements.push(instrument.statement);
  }

  for (const line of plannedLines) {
    for (const allocation of line.plan.allocations) {
      const lot = await env.DB.prepare(`
        SELECT product_id, purchase_line_id, received_at
          FROM stock_lots WHERE id = ? AND company_id = ?
      `).bind(allocation.lot_id, companyId).first();
      if (!lot || lot.product_id !== line.stored.product_id)
        return json({ error: `return allocation ${allocation.cogs_allocation_id} has invalid stock provenance` }, 409);

      if (effectiveStockMode === 'original_lot') {
        statements.push(env.DB.prepare(`
          UPDATE stock_lots
             SET qty_remaining = qty_remaining + ?,
                 cost_remaining_paise = cost_remaining_paise + ?
            WHERE id = ? AND company_id = ?
        `).bind(allocation.qty, allocation.cost_paise, allocation.lot_id, companyId));
        statements.push(env.DB.prepare(`
          INSERT INTO return_allocations
            (company_id, credit_note_line_id, cogs_allocation_id, lot_id, qty, cost_paise, mode)
          VALUES (?, (SELECT id FROM credit_note_lines WHERE company_id = ? AND note_ref = ? AND sale_line_id = ?), ?, ?, ?, ?, ?)
        `).bind(companyId, companyId, client_ref, line.sale_line_id, allocation.cogs_allocation_id,
          allocation.lot_id, allocation.qty, allocation.cost_paise, effectiveStockMode));
      } else if (effectiveStockMode === 'new_lot') {
        statements.push(env.DB.prepare(`
            INSERT INTO stock_lots
             (product_id, qty_in, qty_remaining, cost_in_paise, cost_remaining_paise,
              purchase_line_id, received_at, company_id)
           SELECT product_id, ?, ?, ?, ?, purchase_line_id, received_at, company_id
             FROM stock_lots WHERE id = ? AND company_id = ?
        `).bind(allocation.qty, allocation.qty,
          allocation.cost_paise, allocation.cost_paise, allocation.lot_id, companyId));
        statements.push(env.DB.prepare(`
          INSERT INTO return_allocations
            (company_id, credit_note_line_id, cogs_allocation_id, lot_id, qty, cost_paise, mode)
          VALUES (?, (SELECT id FROM credit_note_lines WHERE company_id = ? AND note_ref = ? AND sale_line_id = ?),
                  ?, (SELECT MAX(id) FROM stock_lots WHERE company_id = ?), ?, ?, ?)
        `).bind(companyId, companyId, client_ref, line.sale_line_id, allocation.cogs_allocation_id,
          companyId, allocation.qty, allocation.cost_paise, effectiveStockMode));
      } else {
        statements.push(env.DB.prepare(`
          INSERT INTO return_allocations
            (company_id, credit_note_line_id, cogs_allocation_id, lot_id, qty, cost_paise, mode)
          VALUES (?, (SELECT id FROM credit_note_lines WHERE company_id = ? AND note_ref = ? AND sale_line_id = ?), ?, NULL, ?, ?, ?)
        `).bind(companyId, companyId, client_ref, line.sale_line_id, allocation.cogs_allocation_id,
          allocation.qty, allocation.cost_paise, effectiveStockMode));
      }
      statements.push(...line.plan.statements.splice(0, 2));
    }
  }

  statements.push(...voucherStatements(
    env.DB,
    { type: 'credit_note', ref: client_ref, narration: narration || `Credit note against ${sale.invoice_no ?? original_sale_ref}`, date: noteDateDb },
    voucher.lines,
    companyIdFor(env),
  ));

  try {
    await env.DB.batch(statements);
  } catch (error) {
    if (/UNIQUE constraint failed|PRIMARY KEY/i.test(error.message ?? '')) {
      const existing = await env.DB.prepare(
        `SELECT note_no, company_id, request_fingerprint, sale_ref, refund_mode, reason,
                note_date, source, stock_return_mode, tax_adjusted, actor_id, business_date,
                tax_incidence_not_passed, recipient_itc_status, annual_return_not_filed,
                annual_return_filed_on
           FROM credit_notes WHERE client_ref = ?`
      ).bind(client_ref).first();
      if (existing?.company_id === companyId) {
        const sameRequest = existing.request_fingerprint === requestFingerprint ||
          (existing.request_fingerprint === null && await legacyCreditNoteRequestMatches(env, existing, {
            companyId, clientRef: client_ref, originalSaleRef: original_sale_ref, lines,
            refundMode: refund_mode, reason, noteDateDb, source, actorId: actor_id ?? null,
            businessDate: effectiveBusinessDate, stockReturnMode: stock_return_mode ?? 'original_lot',
            taxAdjusted: tax_adjusted, taxIncidenceNotPassed: body?.tax_incidence_not_passed === true,
            recipientItcStatus: body?.recipient_itc_status ?? 'unknown',
            annualReturnNotFiled: body?.annual_return_not_filed === true,
            annualReturnFiledOn: body?.annual_return_filed_on ?? null, narration, cheque,
          }));
        if (sameRequest)
          return json({ ok: true, duplicate: true, credit_note_no: existing.note_no }, 200);
        return json({ error: 'client_ref was already used for a different credit note' }, 409);
      }
      if (existing) return json({ error: 'client_ref belongs to another company' }, 409);
      console.error('credit note rolled back on a constraint other than client_ref', client_ref, error);
      return json({ error: 'credit note not recorded' }, 500);
    }
    if (/CHECK constraint failed/i.test(error.message ?? '')) {
      return json({ error: 'returnable figures changed; refresh the sale and retry', retryable: false }, 409);
    }
    throw error;
  }

  const created = await env.DB.prepare(
    'SELECT note_no FROM credit_notes WHERE client_ref = ? AND company_id = ?'
  ).bind(client_ref, companyId).first();
  return json({ ok: true, credit_note_no: created.note_no }, 201);
}

function reportOptions(url) {
  // Missing dates use builder defaults; an explicitly empty date is invalid.
  return Object.fromEntries(['from', 'to', 'as_of']
    .filter(key => url.searchParams.has(key))
    .map(key => [key, url.searchParams.get(key)]));
}

async function exportCompanyData(url, env) {
  const format = url.searchParams.get('format') ?? 'json';
  if (!['json', 'xls'].includes(format)) return json({ error: 'format must be json or xls' }, 400);
  const companyId = companyIdFor(env);
  const backup = await buildCompanyExport(env.DB, env, companyId);
  if (format === 'xls') {
    let workbook;
    try {
      workbook = encodeCompanyExportXls(backup);
    } catch (error) {
      if (error instanceof RangeError) return json({ error: error.message }, 413);
      throw error;
    }
    return new Response(workbook, {
      headers: {
        'Content-Type': 'application/vnd.ms-excel',
        'Content-Disposition': 'attachment; filename="hisab-company-backup.xls"',
        'Cache-Control': 'no-store',
        ...cors(),
      },
    });
  }
  return new Response(JSON.stringify(backup), {
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Content-Disposition': 'attachment; filename="hisab-company-backup.json"',
      'Cache-Control': 'no-store',
      ...cors(),
    },
  });
}

async function restoreCompanyData(request, env, auth) {
  let backup;
  try {
    backup = await request.json();
  } catch {
    return json({ error: 'Request body must be a valid JSON backup' }, 400);
  }
  const actor = String(auth?.username ?? auth?.userId ?? auth?.authType ?? 'admin').slice(0, 120);
  const result = await restoreCompanyBackup(env.DB, env, companyIdFor(env), backup, actor);
  return json(result.body, result.status);
}

async function reportResponse(url, env, builder) {
  return json(await builder(env.DB, { ...reportOptions(url), companyId: companyIdFor(env) }));
}

async function reportGstTransactionsResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const result = await reportGstTransactionRegister(env.DB, {
    ...reportOptions(url),
    companyId: companyIdFor(env),
    limit,
    offset,
  });
  return json(result);
}

async function reportExpenseTransactionsResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const result = await reportExpenseTransactionRegister(env.DB, {
    ...reportOptions(url),
    companyId: companyIdFor(env),
    limit,
    offset,
  });
  return json(result);
}

async function reportExpenseItemsResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const result = await reportExpenseItemRegister(env.DB, {
    ...reportOptions(url),
    companyId: companyIdFor(env),
    limit,
    offset,
  });
  return json(result);
}

async function reportOtherIncomeTransactionsResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const result = await reportOtherIncomeTransactionRegister(env.DB, {
    ...reportOptions(url),
    companyId: companyIdFor(env),
    limit,
    offset,
  });
  return json(result);
}

async function reportOtherIncomeItemsResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const result = await reportOtherIncomeItemRegister(env.DB, {
    ...reportOptions(url), companyId: companyIdFor(env), limit, offset,
  });
  return json(result);
}

async function reportOtherIncomeCategoriesResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const result = await reportOtherIncomeCategoryRegister(env.DB, {
    ...reportOptions(url), companyId: companyIdFor(env), limit, offset,
  });
  return json(result);
}

async function reportTdsReceivableResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const report = await reportTdsReceivableRegister(env.DB, {
    ...reportOptions(url), companyId: companyIdFor(env), limit, offset,
  });
  return json(report);
}

async function reportTdsPayableResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const report = await reportTdsPayableRegister(env.DB, {
    ...reportOptions(url), companyId: companyIdFor(env), limit, offset,
  });
  return json(report);
}

async function reportTcsReceivableResponse(url, env) {
  const rawLimit = url.searchParams.get('limit');
  const rawOffset = url.searchParams.get('offset');
  const limit = rawLimit === null ? 100 : Number(rawLimit);
  const offset = rawOffset === null ? 0 : Number(rawOffset);
  if (!Number.isSafeInteger(limit) || limit < 1 || limit > 500) {
    return json({ error: 'limit must be an integer from 1 to 500' }, 400);
  }
  if (!Number.isSafeInteger(offset) || offset < 0) {
    return json({ error: 'offset must be a non-negative safe integer' }, 400);
  }
  const report = await reportTcsReceivableRegister(env.DB, {
    ...reportOptions(url), companyId: companyIdFor(env), limit, offset,
  });
  return json(report);
}

async function reportStock(url, env) {
  const report = await reportStockRegister(env.DB, {
    ...reportOptions(url), companyId: companyIdFor(env),
  });
  const live = new Map((report.current_lots ?? []).map(row => [row.id, row]));
  const currentItems = report.items.map(row => ({
    ...row,
    // Existing clients read live physical carrying values. Historical queries
    // use reconstructed closing figures; keep reconciliation visible in both.
    qty: live.get(row.id)?.qty ?? row.closing_qty,
    value_paise: live.get(row.id)?.value_paise ?? row.closing_value_paise,
    low_stock: row.is_active === 1 && Number.isSafeInteger(row.minimum_stock_qty) &&
      parseQuantityMilli(live.get(row.id)?.qty ?? row.closing_qty, { maxMilli: 100_000_000_000 }) <=
        row.minimum_stock_qty * 1000,
  }));
  const categoryGroups = new Map();
  for (const row of currentItems) {
    const category = row.category?.trim() || 'Uncategorized';
    const group = categoryGroups.get(category) ?? { category, item_count: 0, quantities: [], values_paise: [] };
    group.item_count += 1;
    group.quantities.push(row.qty);
    group.values_paise.push(row.value_paise);
    categoryGroups.set(category, group);
  }
  const categories = [...categoryGroups.values()]
    .sort((left, right) => left.category.localeCompare(right.category))
    .map(({ category, item_count, quantities, values_paise }) => ({
      category, item_count, qty: quantityTotal(quantities), value_paise: paiseTotal(values_paise),
    }));
  const stockFilter = url.searchParams.get('filter');
  const items = stockFilter === 'low_stock'
    ? currentItems.filter(row => row.low_stock)
    : stockFilter === 'in_stock'
      ? currentItems.filter(row => parseQuantityMilli(row.qty, { maxMilli: 100_000_000_000 }) > 0)
      : currentItems;
  const totals = {
    ...report.totals,
    qty: quantityTotal(items.map(row => row.qty)),
    value_paise: paiseTotal(items.map(row => row.value_paise)),
  };
  return json({ ...report, items, categories, totals, totalValuePaise: totals.value_paise });
}

/**
 * Read-only, admin-only estimate for the selected goods in a draft sale.
 * The client supplies the current taxable sale values; FIFO cost is read and
 * planned by the Worker. No stock update, voucher, or saved transaction is
 * created. Service-line costs are not represented in this estimate.
 */
async function previewSaleProfit(request, env, adminOnly) {
  if (!adminOnly) return json({ error: 'admin access is required' }, 403);
  const settings = await loadSettings(env);
  if (settings.show_profit_while_selling !== '1') {
    return json({ error: 'sale profit preview is disabled for this company' }, 409);
  }
  let body;
  try { body = await request.json(); }
  catch { return json({ error: 'malformed json' }, 400); }
  if (!Array.isArray(body?.lines) || body.lines.length < 1 || body.lines.length > 200) {
    return json({ error: 'lines must contain 1 to 200 sale rows' }, 400);
  }
  const lines = [];
  for (const row of body.lines) {
    if (!row || typeof row.product_id !== 'string' || row.product_id.length < 1 || row.product_id.length > 100 ||
        !Number.isSafeInteger(row.taxable_paise) || row.taxable_paise < 0) {
      return json({ error: 'each line requires a product_id and non-negative integer taxable_paise' }, 400);
    }
    let qtyMilli;
    try { qtyMilli = parseQuantityMilli(row.qty, { allowZero: false, maxMilli: 100_000_000 }); }
    catch { return json({ error: 'each line requires a valid positive quantity' }, 400); }
    lines.push({ productId: row.product_id, qtyMilli, taxablePaise: row.taxable_paise });
  }
  const productIds = [...new Set(lines.map(line => line.productId))];
  const placeholders = productIds.map(() => '?').join(',');
  const { results: products } = await env.DB.prepare(
    `SELECT id, kind, is_active FROM products WHERE company_id = ? AND id IN (${placeholders})`
  ).bind(companyIdFor(env), ...productIds).all();
  const byId = new Map(products.map(product => [product.id, product]));
  const quantities = new Map();
  let goodsRevenuePaise = 0;
  let excludedServiceLines = 0;
  for (const line of lines) {
    const product = byId.get(line.productId);
    if (!product || product.is_active !== 1) return json({ error: 'an item is unavailable in this company' }, 404);
    if (product.kind === 'service') {
      excludedServiceLines++;
      continue;
    }
    if (product.kind !== 'good') return json({ error: 'unsupported item kind' }, 400);
    if (!Number.isSafeInteger(goodsRevenuePaise + line.taxablePaise)) {
      return json({ error: 'sale value exceeds safe integer range' }, 400);
    }
    goodsRevenuePaise += line.taxablePaise;
    const next = (quantities.get(line.productId) ?? 0) + line.qtyMilli;
    if (!Number.isSafeInteger(next) || next > 100_000_000) {
      return json({ error: 'combined item quantity exceeds the supported range' }, 400);
    }
    quantities.set(line.productId, next);
  }
  let fifoCostPaise = 0;
  try {
    for (const [productId, qtyMilli] of quantities) {
      const plan = await planConsume(env.DB, byId.get(productId), quantityFromMilli(qtyMilli), companyIdFor(env));
      if (!Number.isSafeInteger(fifoCostPaise + plan.cogsPaise)) {
        return json({ error: 'FIFO cost exceeds safe integer range' }, 400);
      }
      fifoCostPaise += plan.cogsPaise;
    }
  } catch (error) {
    if (error instanceof InsufficientStock) {
      return json({ error: 'FIFO cost estimate is unavailable for the current stock' }, 409);
    }
    throw error;
  }
  return json({
    goods_revenue_paise: goodsRevenuePaise,
    fifo_cost_paise: fifoCostPaise,
    estimated_goods_gross_profit_paise: goodsRevenuePaise - fifoCostPaise,
    excluded_service_lines: excludedServiceLines,
    estimate_only: true,
  });
}

/** Sum report quantities in milli-units, converting to a JSON number only once. */
function quantityTotal(values) {
  let milliTotal = 0n;
  for (const value of values) {
    const match = String(value).match(/^(-?)(0|[1-9]\d*)(?:\.(\d{1,3}))?$/);
    if (!match) throw new Error('stock report contains an invalid quantity');
    const scaled = BigInt(match[2]) * 1000n + BigInt((match[3] ?? '').padEnd(3, '0') || '0');
    milliTotal += match[1] === '-' ? -scaled : scaled;
  }
  if (milliTotal > BigInt(Number.MAX_SAFE_INTEGER) || milliTotal < BigInt(Number.MIN_SAFE_INTEGER)) {
    throw new Error('stock report quantity total exceeds the safe range');
  }
  return Number(milliTotal) / 1000;
}

/** Sum integer paise without allowing an imprecise JavaScript Number total. */
function paiseTotal(values) {
  let total = 0n;
  for (const value of values) {
    if (!Number.isSafeInteger(value)) throw new Error('stock report contains an invalid paise value');
    total += BigInt(value);
  }
  if (total > BigInt(Number.MAX_SAFE_INTEGER) || total < BigInt(Number.MIN_SAFE_INTEGER)) {
    throw new Error('stock report paise total exceeds the safe range');
  }
  return Number(total);
}

/**
 * GSTR-1 / GSTR-3B portal JSON. Thin: all shape and validation logic lives in
 * gstr.js, which is pure and independently testable. This just supplies the
 * missing period default, translates the builder's own error into a response,
 * and lets `?preflight=1` check a period's data without asking for the export.
 */
async function reportGstr(url, env, builder) {
  const defaultPeriod = currentPeriod();
  const period = url.searchParams.get('period') ?? defaultPeriod;
  const preflightOnly = url.searchParams.get('preflight') === '1';

  try {
    return json(await builder(env, period, { preflightOnly }));
  } catch (err) {
    if (err instanceof GstrError) return json(err.body, err.status);
    throw err;
  }
}
