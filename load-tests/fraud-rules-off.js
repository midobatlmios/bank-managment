// Switches VELOCITY and REPEATED_FAILURES off and leaves them off. For a series of runs: switch them off
// once, run the scenarios (their setup then finds them already off and their teardown leaves them off),
// wait until the ledger's outbox has no PENDING events (fraud-service checks every completed transfer
// again when its event arrives), then run restore-fraud-rules.js. Usage: k6 run load-tests/fraud-rules-off.js
import { fraudRulesOff } from './lib/bank.js';

export const options = { vus: 1, iterations: 1 };

export default function () {
    fraudRulesOff();
}
