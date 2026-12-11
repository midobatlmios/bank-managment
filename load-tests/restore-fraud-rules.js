// Puts VELOCITY and REPEATED_FAILURES back on. For a run stopped with Ctrl+C, where teardown()
// may not have run. Usage: k6 run load-tests/restore-fraud-rules.js
import { allLoadRulesOn } from './lib/bank.js';

export const options = { vus: 1, iterations: 1 };

export default function () {
    allLoadRulesOn();
}
