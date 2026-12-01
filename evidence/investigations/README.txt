Both investigations are intentionally introduced defects in separate JobQueue.java copies.
Run the timeout commands from README.txt to reproduce. Paths below are relative to
this directory. Each change.txt records the source excerpt before and after repair.

1. missing-empty-release (semaphore mode, tiny input)
Symptom: mutated/queue-exit.txt contains 124 after an external 2 s timeout.
mutated/summary.txt is empty because the program writes its summary after joins.
The capacity is 1. The first put consumes the only empty permit. Removing that
record frees the physical slot, but the mutated get never restores the permit.
Producers then wait for empty and consumers eventually wait for full. Main
cannot finish joining producers. This is a hypothesis from the permit accounting
that explains the observed timeout. Restore empty.release() after unlocking.
The restored rerun terminated with status 0 and its checker accepted all 12 jobs.

2. wrong-done-result (condition-variable mode, public input)
Symptom: the mutated program terminated but reported result_sum=3858. The
independent checker exited 1 and reported an incorrect DONE result. The trace and
exact event number are in mutated/. The line passing the computed result to done
added an extra 1 to every job, so the sum was six too large. Remove the extra 1.
The restored rerun exited 0 and the checker accepted result_sum=3852.
