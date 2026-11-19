/**
 * Project + timesheet validation (Phase 3 Slice B). Pure functions, no server.
 *
 * These prove the capture shapes reject bad input before it reaches D1: a float
 * budget or a float minute count (money and time are never float), a window
 * that ends before it starts, a non-date work date, and a rate attached to a
 * non-billable entry. None of this posts anything.
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';

import {
  validateProject,
  validateTimesheet,
  PROJECT_STATUSES,
  Invalid,
} from '../src/projects.js';

const rejects = (fn, why) => assert.throws(fn, Invalid, `should reject: ${why}`);

// --- projects --------------------------------------------------------------

test('a minimal project normalises with defaults', () => {
  const p = validateProject({ code: 'PRJ-1', name: '  Website build  ' });
  assert.equal(p.code, 'PRJ-1');
  assert.equal(p.name, 'Website build');
  assert.equal(p.status, 'active');
  assert.equal(p.client_ref, null);
  assert.equal(p.budget_paise, null);
  assert.equal(p.start_date, null);
  assert.equal(p.end_date, null);
  assert.equal(p.cost_center, null);
  assert.equal(p.actor_id, null);
  assert.equal(p.business_date, null);
});

test('a full project is accepted', () => {
  const p = validateProject({
    code: 'AMC/26-27/01', name: 'Annual maintenance', client_ref: 'Acme Ltd',
    budget_paise: 500000, start_date: '2026-04-01', end_date: '2027-03-31',
    status: 'on_hold', cost_center: 'CC-10', actor_id: 'device-7',
    business_date: '2026-04-01',
  });
  assert.equal(p.code, 'AMC/26-27/01');
  assert.equal(p.budget_paise, 500000);
  assert.equal(p.status, 'on_hold');
  assert.equal(p.client_ref, 'Acme Ltd');
  assert.equal(p.cost_center, 'CC-10');
});

test('every project status is accepted', () => {
  for (const s of PROJECT_STATUSES) {
    assert.equal(validateProject({ code: 'P', name: 'n', status: s }).status, s);
  }
});

test('a project with no code or name is rejected', () => {
  rejects(() => validateProject({ name: 'no code' }), 'missing code');
  rejects(() => validateProject({ code: 'P' }), 'missing name');
  rejects(() => validateProject({ code: 'bad code!', name: 'n' }), 'bad code chars');
  rejects(() => validateProject({ code: 'P', name: '   ' }), 'blank name');
});

test('a float or negative budget is rejected; zero is allowed', () => {
  rejects(() => validateProject({ code: 'P', name: 'n', budget_paise: 1.5 }), 'float budget');
  rejects(() => validateProject({ code: 'P', name: 'n', budget_paise: -1 }), 'negative budget');
  assert.equal(validateProject({ code: 'P', name: 'n', budget_paise: 0 }).budget_paise, 0);
});

test('an unknown status is rejected', () => {
  rejects(() => validateProject({ code: 'P', name: 'n', status: 'archived' }), 'bad status');
});

test('a non-date or reversed window is rejected', () => {
  rejects(() => validateProject({ code: 'P', name: 'n', start_date: '2026-02-30' }), 'impossible date');
  rejects(() => validateProject({ code: 'P', name: 'n', start_date: 'soon' }), 'non-date');
  rejects(
    () => validateProject({ code: 'P', name: 'n', start_date: '2026-05-01', end_date: '2026-04-01' }),
    'end before start',
  );
});

test('a project partial updates only supplied fields', () => {
  const p = validateProject({ status: 'completed' }, { partial: true });
  assert.deepEqual(Object.keys(p), ['status']);
  assert.equal(p.status, 'completed');
  rejects(() => validateProject({}, { partial: true }), 'empty partial');
});

// --- timesheets ------------------------------------------------------------

test('a minimal billable timesheet normalises', () => {
  const e = validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 90 });
  assert.equal(e.project_id, 1);
  assert.equal(e.minutes, 90);
  assert.equal(e.billable, 1);
  assert.equal(e.rate_paise, null);
  assert.equal(e.service_item_id, null);
  assert.equal(e.actor_id, null);
  assert.equal(e.narration, null);
});

test('a full timesheet is accepted', () => {
  const e = validateTimesheet({
    project_id: 3, service_item_id: 'consulting', work_date: '2026-04-02',
    minutes: 120, billable: true, rate_paise: 500000, actor_id: 'u-1',
    narration: 'kickoff call',
  });
  assert.equal(e.service_item_id, 'consulting');
  assert.equal(e.billable, 1);
  assert.equal(e.rate_paise, 500000);
  assert.equal(e.narration, 'kickoff call');
});

test('billable accepts booleans and 0/1 and rejects junk', () => {
  assert.equal(validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, billable: false }).billable, 0);
  assert.equal(validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, billable: 0 }).billable, 0);
  rejects(
    () => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, billable: 'yes' }),
    'string billable',
  );
});

test('a float, zero or missing minute count is rejected', () => {
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1.5 }), 'float minutes');
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 0 }), 'zero minutes');
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: -5 }), 'negative minutes');
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-04-02' }), 'missing minutes');
});

test('a bad project id is rejected', () => {
  rejects(() => validateTimesheet({ project_id: 0, work_date: '2026-04-02', minutes: 1 }), 'zero id');
  rejects(() => validateTimesheet({ project_id: 'x', work_date: '2026-04-02', minutes: 1 }), 'non-numeric id');
});

test('a non-date work date is rejected', () => {
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-13-01', minutes: 1 }), 'bad month');
});

test('a float or negative timesheet rate is rejected', () => {
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, rate_paise: 1.5 }), 'float rate');
  rejects(() => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, rate_paise: -1 }), 'negative rate');
});

test('a non-billable entry cannot carry a positive rate', () => {
  rejects(
    () => validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, billable: false, rate_paise: 500 }),
    'rate on non-billable',
  );
  // zero rate on a non-billable is fine (it is just "no rate").
  assert.equal(
    validateTimesheet({ project_id: 1, work_date: '2026-04-02', minutes: 1, billable: false, rate_paise: 0 }).rate_paise,
    0,
  );
});
