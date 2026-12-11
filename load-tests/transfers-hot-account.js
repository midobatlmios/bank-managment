// §14 scenario 2: everyone sends from the same 5 accounts. Every transfer from one account waits for
// the one before it (SELECT ... FOR UPDATE on the account row): this measures lock contention
// (experiment 4: pessimistic vs optimistic locking). Tiny amounts, so the 5 accounts last many runs.
import exec from 'k6/execution';
import { amountBetween, commonThresholds, customers, fraudRulesOff, fraudRulesOn, randomCustomer, stages, transfer } from './lib/bank.js';

const HOT = 5;
const HOT_IDS = Array.from({ length: HOT }, (_, i) => customers[i].accountId);

export const options = {
    stages: stages(),
    thresholds: commonThresholds,
    setupTimeout: '1m',
};

export function setup() {
    return { rulesOff: fraudRulesOff() };
}

export default function () {
    // The first 5 demo customers are the hot ones; each VU always uses the same one.
    const from = customers[(exec.vu.idInTest - 1) % HOT];
    // To a cold account. Compared by id: a SharedArray hands out a fresh copy of a row each time,
    // so indexOf() never finds it (that mistake made this loop endless in the first test run).
    let to = randomCustomer(from);
    while (HOT_IDS.includes(to.accountId)) {
        to = randomCustomer(from);
    }
    // Tiny amounts: 5 accounts paying ~300 times a second must still have money after many runs.
    transfer(from, to, amountBetween(0.01, 0.1));
}

export function teardown(data) {
    fraudRulesOn(data.rulesOff);
}
