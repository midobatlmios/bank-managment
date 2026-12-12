// §14 scenario 1: random transfers between the 1,000 demo accounts, ramping up to VUS (200) users.
// Each VU sends from its own 5 customers in turn (VU 1: customers 1, 201, 401...), so all 1,000
// accounts send, and pays a random other account: little lock contention, the "normal day".
import exec from 'k6/execution';
import { amountBetween, commonThresholds, customers, fraudRulesOff, fraudRulesOn, loginAll, randomCustomer, stages, summaryTrendStats, transfer, useTokens } from './lib/bank.js';

export const options = {
    stages: stages(),
    thresholds: commonThresholds,
    summaryTrendStats,
    setupTimeout: '5m',
};

export function setup() {
    // Logins first: if one fails, setup stops before any fraud rule is switched off (teardown would not run).
    const logins = loginAll();
    return Object.assign(logins, { rulesOff: fraudRulesOff() });
}

export default function (data) {
    useTokens(data);
    const vus = Number(__ENV.VUS || 200);
    const own = Math.max(1, Math.floor(customers.length / vus));
    const index = (exec.vu.idInTest - 1 + vus * (exec.vu.iterationInScenario % own)) % customers.length;
    const from = customers[index];
    transfer(from, randomCustomer(from), amountBetween(1, 50));
}

export function teardown(data) {
    fraudRulesOn(data.rulesOff);
}
