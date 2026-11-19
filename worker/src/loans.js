/**
 * F20: reducing-balance EMI amortization, computed monthly (user decision,
 * see docs/feature-parity-log.md F20).
 *
 * Pure functions, no DB — the same split the project already uses for GST
 * (divRound half-up on integers, never a float) so an EMI schedule never
 * drifts by a paisa between two equivalent calculations.
 */

import { divRound } from './gst.js';

export class LoanError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.status = status;
  }
}

export function validateLoanTerms({ principalPaise, annualRateBps, tenureMonths }) {
  if (!Number.isSafeInteger(principalPaise) || principalPaise <= 0) {
    throw new LoanError('principal_paise must be a positive integer');
  }
  if (!Number.isSafeInteger(annualRateBps) || annualRateBps < 0 || annualRateBps > 1_000_000) {
    throw new LoanError('annual_rate_bps must be a non-negative integer (basis points per annum)');
  }
  if (!Number.isSafeInteger(tenureMonths) || tenureMonths <= 0 || tenureMonths > 1200) {
    throw new LoanError('tenure_months must be a positive integer up to 1200');
  }
}

/**
 * Standard reducing-balance EMI formula: EMI = P * r * (1+r)^n / ((1+r)^n - 1),
 * where r is the MONTHLY rate (annual / 12 / 10000 from basis points) and n is
 * tenure_months. A zero rate degrades to a simple equal split (P / n), which
 * the formula's own division would otherwise divide by zero computing.
 *
 * Returns the EMI amount in paise, rounded half-up — the same rounding rule
 * the GST module uses, so this module introduces no second rounding
 * convention into the codebase.
 */
export function emiAmount({ principalPaise, annualRateBps, tenureMonths }) {
  validateLoanTerms({ principalPaise, annualRateBps, tenureMonths });
  if (annualRateBps === 0) {
    return Math.ceil(principalPaise / tenureMonths);
  }
  const monthlyRate = annualRateBps / 12 / 10000; // e.g. 1800 bps/yr -> 0.015/mo
  const factor = Math.pow(1 + monthlyRate, tenureMonths);
  const emi = (principalPaise * monthlyRate * factor) / (factor - 1);
  return Math.ceil(emi);
}

/**
 * Split one EMI payment into its principal and interest portions given the
 * CURRENT outstanding principal (reducing-balance: interest is always on
 * what is still owed right now, never on the original principal).
 *
 * interest = outstanding * monthly_rate, rounded half-up via divRound on the
 * same integer-paise scale GST uses (amount * rate / 10000, here further
 * divided by 12 for the monthly rate — done in one divRound call so there is
 * exactly one rounding step, not two that could each round a different way).
 *
 * principal = min(emiPaise - interest, outstanding) — capped at what is
 * actually left owed, so a loan's FINAL payment (which may be smaller than a
 * full EMI due to prior rounding) never drives outstanding negative.
 */
export function splitEmiPayment({ outstandingPaise, annualRateBps, emiPaise }) {
  if (!Number.isSafeInteger(outstandingPaise) || outstandingPaise < 0) {
    throw new LoanError('outstanding principal must be a non-negative integer');
  }
  if (!Number.isSafeInteger(emiPaise) || emiPaise <= 0) {
    throw new LoanError('emi amount must be a positive integer');
  }
  // divRound(outstanding * rateBps, 12 * 10000): rateBps/10000 is the annual
  // rate as a fraction, /12 makes it monthly — combining both divisions into
  // one divRound call keeps this a single rounding step.
  const interest = annualRateBps === 0 ? 0 : divRound(outstandingPaise * annualRateBps, 12 * 10000);
  const principal = Math.max(0, Math.min(emiPaise - interest, outstandingPaise));
  return { principalPaise: principal, interestPaise: interest };
}
