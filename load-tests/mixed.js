// §14 scenario 4: 70% statement reads, 30% transfers, like a normal day where people look more than
// they pay. Same customers as transfers-random.js.
import exec from 'k6/execution';
import { amountBetween, commonThresholds, customers, fraudRulesOff, fraudRulesOn, randomCustomer, stages, statement, transfer } from './lib/bank.js';

export const options = {
    stages: stages(),
    thresholds: commonThresholds,
    setupTimeout: '1m',
};

export function setup() {
    return { rulesOff: fraudRulesOff() };
}

export default function () {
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
