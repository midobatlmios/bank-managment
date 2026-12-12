// §14 scenario 3: statement reads with paging. Each VU reads its 5 customers' statements, pages 0 to 2
// (newest first, 20 lines a page). Measures the statement query and its index (experiment 3:
// idx_account_time). Run it after a transfer scenario, so the statements have lines to show.
import exec from 'k6/execution';
import { commonThresholds, customers, loginAll, stages, statement, summaryTrendStats, useTokens } from './lib/bank.js';

export const options = {
    stages: stages(),
    thresholds: commonThresholds,
    setupTimeout: '5m',
    summaryTrendStats,
};

export function setup() {
    return loginAll();
}

export default function (data) {
    useTokens(data);
    // Each VU reads for its own 5 customers in turn (like the transfer scripts), so it logs in 5 times,
    // not once per read: a login costs a BCrypt check and would hide the statement query's time.
    const vus = Number(__ENV.VUS || 200);
    const own = Math.max(1, Math.floor(customers.length / vus));
    const customer = customers[(exec.vu.idInTest - 1 + vus * (exec.vu.iterationInScenario % own)) % customers.length];
    statement(customer, Math.floor(Math.random() * 3));
}
