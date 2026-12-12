// §14 scenario 2: everyone sends from the same 5 accounts. Every transfer from one account waits for
// the one before it (SELECT ... FOR UPDATE on the account row): this measures lock contention
// (experiment 4: pessimistic vs optimistic locking). The 5 are the demo accounts with the most money,
// chosen in setup(), so a hot account never measures refusals for lack of money.
import exec from 'k6/execution';
import { amountBetween, commonThresholds, customers, fraudRulesOff, fraudRulesOn, loginAll, randomCustomer, richestCustomers, stages, summaryTrendStats, transfer, useTokens } from './lib/bank.js';

const HOT = 5;

export const options = {
    stages: stages(),
    thresholds: commonThresholds,
    summaryTrendStats,
    setupTimeout: '5m',
};

export function setup() {
    // Logins first: if one fails, setup stops before any fraud rule is switched off (teardown would not run).
    const logins = loginAll();
    const hot = richestCustomers(logins.tokens, HOT);
    return Object.assign(logins, { hot, rulesOff: fraudRulesOff() });
}

export default function (data) {
    useTokens(data);
    // Each VU always sends from the same one of the 5 hot accounts.
    const from = customers[data.hot[(exec.vu.idInTest - 1) % HOT]];
    const hotIds = data.hot.map((index) => customers[index].accountId);
    // To a cold account. Compared by id: a SharedArray hands out a fresh copy of a row each time,
    // so indexOf() never finds it (that mistake made this loop endless in the first test run).
    let to = randomCustomer(from);
    while (hotIds.includes(to.accountId)) {
        to = randomCustomer(from);
    }
    // Tiny amounts: 5 accounts paying many times a second must still have money at the end.
    transfer(from, to, amountBetween(0.01, 0.1));
}

export function teardown(data) {
    fraudRulesOn(data.rulesOff);
}
