// §14 scenario 4: 70% statement reads, 30% transfers, like a normal day where people look more than
// they pay. Same customers as transfers-random.js.
import exec from 'k6/execution';
import { amountBetween, commonThresholds, customers, fraudRulesOff, fraudRulesOn, loginAll, randomCustomer, stages, statement, summaryTrendStats, transfer, useTokens } from './lib/bank.js';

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
    const customer = customers[(exec.vu.idInTest - 1 + vus * (exec.vu.iterationInScenario % own)) % customers.length];
    if (Math.random() < 0.7) {
        statement(customer, Math.floor(Math.random() * 3));
    } else {
        transfer(customer, randomCustomer(customer), amountBetween(1, 50));
    }
}

export function teardown(data) {
    fraudRulesOn(data.rulesOff);
}
