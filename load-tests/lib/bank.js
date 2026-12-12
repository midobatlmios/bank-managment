// Shared helpers for the k6 scenarios (DESIGN §14, task 6.4). Everything goes through the gateway.
//
// Environment (set them in the shell that runs k6, never in a file):
//   DEMO_PASSWORD   the demo customers' password (task 6.3)                     required
//   ADMIN_PASSWORD  admin@bank.local's password, to switch 2 fraud rules off    required
//   BASE_URL        default http://127.0.0.1:8080 (the gateway)
//   PROFILE         "smoke" = 1 minute, small; anything else = the full ramp to VUS
//   VUS             peak virtual users, default 200
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { SharedArray } from 'k6/data';
import { Counter, Rate } from 'k6/metrics';
import exec from 'k6/execution';

export const BASE_URL = __ENV.BASE_URL || 'http://127.0.0.1:8080';
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || 'admin@bank.local';

// Written by the ledger's demo profile: email,userId,accountId,accountNumber (no passwords).
export const customers = new SharedArray('demo customers', () => {
    const lines = open('../data/demo-customers.csv').split(/\r?\n/).filter((line) => line.trim() !== '');
    return lines.slice(1).map((line) => {
        const [email, userId, accountId, accountNumber] = line.split(',');
        return { email, userId: Number(userId), accountId: Number(accountId), accountNumber };
    });
});

// 4xx answers the bank gives on purpose (e.g. 422 INSUFFICIENT_FUNDS) are outcomes, not failures:
// http_req_failed then only counts what is really wrong (5xx, timeouts, 401...).
http.setResponseCallback(http.expectedStatuses({ min: 200, max: 299 }, 422));

/** Every transfer answer, by HTTP status: 201 COMPLETED, 202 ON_HOLD, 422 refused, others. */
export const transferOutcomes = new Counter('transfer_outcomes');

/**
 * Share of transfers the bank took (201 or 202). A 422 is a correct answer, but if most transfers get
 * one, the run measured refusals, not payments: in task 6.5 a run "passed" with 50,891 transfers all
 * refused (ACCOUNT_FROZEN), and in 6.4 one with half of them over the daily limit.
 */
export const transfersAccepted = new Rate('transfers_accepted');

/** Stages for the "ramp up to VUS" of §14, or 1 short minute for PROFILE=smoke. */
export function stages() {
    const vus = Number(__ENV.VUS || 200);
    if (__ENV.PROFILE === 'smoke') {
        const small = Math.min(vus, 20);
        return [
            { duration: '15s', target: small },
            { duration: '30s', target: small },
            { duration: '15s', target: 0 },
        ];
    }
    return [
        { duration: '1m', target: vus },
        { duration: '3m', target: vus },
        { duration: '30s', target: 0 },
    ];
}

export const commonThresholds = {
    // A script error shows as a failed check; real errors as http_req_failed.
    checks: ['rate>0.99'],
    http_req_failed: ['rate<0.01'],
    // A script stuck in a loop "passes" the two above with nothing done (found in the first run).
    iterations: ['count>0'],
    // statements-read.js sends no transfer: a threshold on a metric with no data passes (checked).
    transfers_accepted: ['rate>0.95'],
    // Never fail; they only make k6 show each request type's own times (mixed.js mixes them).
    'http_req_duration{name:transfer}': ['max>=0'],
    'http_req_duration{name:statement}': ['max>=0'],
    'http_req_duration{name:login}': ['max>=0'],
};

/** p99 too: k6 shows only up to p95 by default, and §14's results table has p50, p95 and p99. */
export const summaryTrendStats = ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'];

function required(name) {
    const value = __ENV[name];
    if (!value) {
        fail(`Set ${name} in the environment (see load-tests/README.md)`);
    }
    return value;
}

/** POST /auth/login. A login is a BCrypt check (~0.25 s of CPU on auth): done once per user, not per request. */
export function login(email, password) {
    const response = http.post(`${BASE_URL}/auth/login`, JSON.stringify({ email, password }), {
        headers: { 'Content-Type': 'application/json' },
        tags: { name: 'login' },
    });
    if (!check(response, { 'login 200': (r) => r.status === 200 })) {
        // Wait before the next try: retrying at once turned a slow auth-service into a login storm
        // (first full run of task 6.5).
        sleep(1);
        fail(`login failed for ${email}: ${response.status} ${response.body}`);
    }
    return response.json('accessToken');
}

// --- Logging everyone in before the measured part ---------------------------------------------------
// A login checks the password with BCrypt (~0.25 s) inside a transaction, so auth-service runs at most
// as many logins at once as it has DB connections (10). 200 users logging in during the ramp waited up
// to 98 s for a connection (first full run of task 6.5). So setup() logs all users in first, 10 at a
// time, and the VUs reuse those tokens: the numbers then measure transfers and statements, not BCrypt.
const LOGIN_PARALLEL = 10;

/** In setup(): a token for every demo customer. Returns { at, tokens: { email: token } }. */
export function loginAll() {
    const password = required('DEMO_PASSWORD');
    const tokens = {};
    const started = Date.now();
    for (let i = 0; i < customers.length; i += LOGIN_PARALLEL) {
        const slice = customers.slice(i, i + LOGIN_PARALLEL);
        const responses = http.batch(slice.map((c) => ({
            method: 'POST',
            url: `${BASE_URL}/auth/login`,
            body: JSON.stringify({ email: c.email, password }),
            params: { headers: { 'Content-Type': 'application/json' }, tags: { name: 'setup-login' } },
        })));
        responses.forEach((r, j) => {
            if (r.status !== 200) {
                fail(`setup login failed for ${slice[j].email}: ${r.status} ${r.body}`);
            }
            tokens[slice[j].email] = r.json('accessToken');
        });
    }
    const seconds = (Date.now() - started) / 1000;
    console.log(`setup: ${customers.length} logins in ${seconds.toFixed(1)} s `
        + `(${(customers.length / seconds).toFixed(1)} logins/s, ${LOGIN_PARALLEL} at a time)`);
    return { at: Date.now(), tokens };
}

/**
 * In setup(), after loginAll(): the indexes (in customers) of the n demo accounts with the most money.
 * transfers-hot-account.js sends from them: the first 5 customers had spent their money after a day of
 * runs (task 6.5), and a hot account near its overdraft limit measures refusals, not lock waits.
 */
export function richestCustomers(tokens, n) {
    const balances = [];
    for (let i = 0; i < customers.length; i += 20) {
        const slice = customers.slice(i, i + 20);
        const responses = http.batch(slice.map((c) => ({
            method: 'GET',
            url: `${BASE_URL}/api/accounts/my`,
            params: { headers: { Authorization: `Bearer ${tokens[c.email]}` }, tags: { name: 'setup-balance' } },
        })));
        responses.forEach((r, j) => {
            const account = r.status === 200 ? r.json().find((a) => a.id === slice[j].accountId) : null;
            if (account) {
                balances.push({ index: i + j, balance: Number(account.balance) });
            }
        });
    }
    balances.sort((a, b) => b.balance - a.balance);
    const richest = balances.slice(0, n);
    console.log(`hot accounts: ${richest.map((r) => `${customers[r.index].accountId} (${r.balance.toFixed(2)})`).join(', ')}`);
    return richest.map((r) => r.index);
}

let preparedTokens = null;

/** At the start of default(data): use the tokens setup() made (while they are younger than 8 minutes). */
export function useTokens(data) {
    if (data && data.tokens && Date.now() - data.at < TOKEN_LIFETIME_MS) {
        preparedTokens = data.tokens;
    } else {
        preparedTokens = null;
    }
}

// One cache per VU (each VU is its own JavaScript runtime). Access tokens last 10 minutes: log in again after 8.
const sessions = {};
const TOKEN_LIFETIME_MS = 8 * 60 * 1000;

export function tokenFor(customer) {
    if (preparedTokens && preparedTokens[customer.email]) {
        return preparedTokens[customer.email];
    }
    const session = sessions[customer.email];
    if (session && Date.now() - session.at < TOKEN_LIFETIME_MS) {
        return session.token;
    }
    const token = login(customer.email, required('DEMO_PASSWORD'));
    sessions[customer.email] = { token, at: Date.now() };
    return token;
}

function auth(token, extra) {
    return { headers: Object.assign({ Authorization: `Bearer ${token}` }, extra || {}) };
}

function uuid() {
    // Good enough for an Idempotency-Key: unique per request in a run.
    return 'k6-' + exec.vu.idInTest + '-' + exec.vu.iterationInScenario + '-' + Math.random().toString(36).slice(2);
}

export function randomCustomer(except) {
    for (;;) {
        const candidate = customers[Math.floor(Math.random() * customers.length)];
        if (!except || candidate.accountId !== except.accountId) {
            return candidate;
        }
    }
}

/**
 * A random amount with 2 decimals between min and max. Sent as a JSON number like 12.34: written with
 * at most 2 decimals, it arrives exactly, and the server reads it as a BigDecimal (never a double).
 */
export function amountBetween(min, max) {
    return Number((min + Math.random() * (max - min)).toFixed(2));
}

/** POST /api/transfers. A new Idempotency-Key each time: every call is a new transfer. */
export function transfer(from, to, amount) {
    const params = auth(tokenFor(from), { 'Content-Type': 'application/json', 'Idempotency-Key': uuid() });
    params.tags = { name: 'transfer' };
    const response = http.post(`${BASE_URL}/api/transfers`, JSON.stringify({
        fromAccountId: from.accountId,
        toAccountNumber: to.accountNumber,
        amount: amount,
        description: 'k6 load test',
    }), params);
    transferOutcomes.add(1, { status: String(response.status) });
    transfersAccepted.add(response.status === 201 || response.status === 202);
    check(response, { 'transfer answered 201, 202 or 422': (r) => [201, 202, 422].includes(r.status) });
    return response;
}

/** GET /api/accounts/{id}/statement, one page of 20 lines, newest first. */
export function statement(customer, page) {
    const params = auth(tokenFor(customer));
    params.tags = { name: 'statement' };
    const response = http.get(`${BASE_URL}/api/accounts/${customer.accountId}/statement?page=${page}&size=20`, params);
    check(response, { 'statement 200': (r) => r.status === 200 });
    return response;
}

// --- Fraud rules (decision of task 6.4) ------------------------------------------------------------
// VELOCITY (more than 5 transfers per account in 10 min) would put almost every load-test transfer on
// hold, and REPEATED_FAILURES could then freeze the accounts. Both are switched off for the run and back
// on after it. The pre-check itself still runs on every transfer, so its time stays in the numbers.
const RULES_OFF_DURING_LOAD = ['VELOCITY', 'REPEATED_FAILURES'];

function adminToken() {
    return login(ADMIN_EMAIL, required('ADMIN_PASSWORD'));
}

/** In setup(): switch the rules off; returns the ids it switched off, for teardown(). */
export function fraudRulesOff() {
    const token = adminToken();
    const rules = http.get(`${BASE_URL}/api/fraud/rules`, auth(token)).json();
    const switchedOff = [];
    for (const rule of rules) {
        // Only rules that are on: one the admin had switched off stays off after the run.
        if (RULES_OFF_DURING_LOAD.includes(rule.code) && rule.enabled) {
            const response = http.put(`${BASE_URL}/api/fraud/rules/${rule.id}/disable`, null, auth(token));
            if (response.status !== 200) {
                fail(`could not switch ${rule.code} off: ${response.status} ${response.body}`);
            }
            switchedOff.push(rule.id);
        }
    }
    console.log(`fraud rules switched off for the run: ${RULES_OFF_DURING_LOAD.join(', ')} (${switchedOff.length})`);
    return switchedOff;
}

/** In teardown(): switch back on exactly what setup() switched off. */
export function fraudRulesOn(ruleIds) {
    if (!ruleIds || ruleIds.length === 0) {
        return;
    }
    const token = adminToken();
    for (const id of ruleIds) {
        const response = http.put(`${BASE_URL}/api/fraud/rules/${id}/enable`, null, auth(token));
        check(response, { 'fraud rule back on': (r) => r.status === 200 });
    }
    console.log(`fraud rules switched back on: ${ruleIds.length}`);
}

/** For restore-fraud-rules.js: switch both rules on, whatever they are now. */
export function allLoadRulesOn() {
    const token = adminToken();
    const rules = http.get(`${BASE_URL}/api/fraud/rules`, auth(token)).json();
    fraudRulesOn(rules.filter((rule) => RULES_OFF_DURING_LOAD.includes(rule.code) && !rule.enabled).map((rule) => rule.id));
}
