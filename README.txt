PROJECT 2 | CONCURRENT JOB PROCESSING
Ngoc Nguyen | CSC 4320 / CSC 6320
Evidence environment: Debian GNU/Linux 13 (trixie), x86-64.
Evidence toolchain: OpenJDK 21.0.13.1+2-1-deb13u1-Debian.
Also verified on: macOS with OpenJDK 26.0.1 (targeting Java 17).
Requires Java 17 or later and GNU Make. All assessed programs are Java.
The timeout commands use GNU coreutils. On macOS use GNU timeout (gtimeout
when installed under that name) for the reproduction commands.

SEED
The public case uses 7. The personal and other non-public cases also use
the interim seed 7 because no individual seed was provided. When applicable,
update those configs and recompute the personal settings as specified in the
handout. Rerun and save the corresponding traces and update the design/report.

CLEAN BUILD AND SMALL PROGRAMS
From the extracted root:
    make
    java -cp build Smoke
    java -cp build Race forced
    java -cp build Race repaired

If javac is absent but the jdk.compiler module is present, use the command
used in the evidence environment for compilation:
    make JAVAC='java -m jdk.compiler/com.sun.tools.javac.Main'
Smoke must end with main reporting both joins. The forced and repaired counters
must be 1 and 2 respectively. Actual outputs are in evidence/.

RUN BOTH MODES AND CHECK TRACES
The queue writes events.csv in its working directory. Use a fresh directory
for each run. Use one of these commands from the extracted project root:
    project_dir="$PWD"
    run_dir=$(mktemp -d)
    (cd "$run_dir" && java -cp "$project_dir/build" JobQueue cv "$project_dir/config/public.cfg")
    java -cp build TraceChecker config/public.cfg "$run_dir/events.csv"
    run_dir=$(mktemp -d)
    (cd "$run_dir" && java -cp "$project_dir/build" JobQueue sem "$project_dir/config/public.cfg")
    java -cp build TraceChecker config/public.cfg "$run_dir/events.csv"

REPRODUCE THE REQUIRED MATRIX
These commands create a new evidence directory. Original runs remain in traces/.
    project_dir="$PWD"
    replay_dir=$(mktemp -d)
    for mode in cv sem; do
      for case_name in public tiny no-work few-jobs personal stress; do
        reps=1
        if [ "$case_name" = stress ]; then reps=5; fi
        for ((i=1; i<=reps; i++)); do
          folder="$replay_dir/$mode/$case_name/run$i"
          mkdir -p "$folder"
          cp "config/$case_name.cfg" "$folder/config.cfg"
          (
            cd "$folder" || exit 1
            timeout 10s java -cp "$project_dir/build" JobQueue "$mode" config.cfg >summary.txt 2>&1
            printf '%s\n' "$?" >queue-exit.txt
            java -cp "$project_dir/build" TraceChecker config.cfg events.csv >checker.txt 2>&1
            printf '%s\n' "$?" >checker-exit.txt
          )
        done
      done
    done
    for mode in cv sem; do
      for cfg in config/invalid-*.cfg; do
        folder="$replay_dir/invalid/$mode/$(basename "$cfg" .cfg)"
        mkdir -p "$folder"
        cp "$cfg" "$folder/config.cfg"
        (cd "$folder" || exit 1
         java -cp "$project_dir/build" JobQueue "$mode" config.cfg >rejection.txt 2>&1
         printf '%s\n' "$?" >queue-exit.txt)
      done
    done
    for kind in duplicate-enq wrong-result; do
      java -cp build TraceChecker "traces/corrupted/$kind/config.cfg" "traces/corrupted/$kind/events.csv"
      printf 'exit status %s\n' "$?"
    done

For the valid matrix expect queue/checker exit 0 and PASS for each trace.
Invalid configuration commands and both corrupted traces must exit 1.
The corrupted traces were derived from the preserved traces/cv/public/events.csv.
The duplicate ENQ was inserted after the first ENQ and the sequence was renumbered.
In the other copy the first DONE result was increased by one.

REPRODUCE THE INVESTIGATIONS
The two mutants compile into separate class directories. If using the
module launcher for compilation, replace javac below with
java -m jdk.compiler/com.sun.tools.javac.Main. From the project root:
    project_dir="$PWD"
    investigation_dir=$(mktemp -d)
    for name in missing-empty-release wrong-done-result; do
      cfg=tiny
      mode=sem
      if [ "$name" = wrong-done-result ]; then cfg=public; mode=cv; fi
      folder="$investigation_dir/$name"
      mkdir -p "$folder/mutated" "$folder/restored" "$folder/classes"
      javac -source 17 -target 17 -Xlint:all,-options -cp build -d "$folder/classes" \
        "evidence/investigations/$name/mutated/JobQueue.java"
      (
        cd "$folder/mutated" || exit 1
        timeout 2s java -cp "$folder/classes:$project_dir/build" JobQueue "$mode" "$project_dir/config/$cfg.cfg"
        printf 'mutant queue exit %s\n' "$?"
        if [ "$name" = wrong-done-result ]; then
          java -cp "$project_dir/build" TraceChecker "$project_dir/config/$cfg.cfg" events.csv
          printf 'mutant checker exit %s\n' "$?"
        fi
      )
      (
        cd "$folder/restored" || exit 1
        timeout 10s java -cp "$project_dir/build" JobQueue "$mode" "$project_dir/config/$cfg.cfg"
        java -cp "$project_dir/build" TraceChecker "$project_dir/config/$cfg.cfg" events.csv
      )
    done

FILES AND LIMITATIONS
src/ contains the queue, shared config/workload definitions, and race source.
checker/ contains the independently runnable trace replay program. It shares
only file-format and workload definitions with the queue. config/ holds the
six valid inputs plus four invalid inputs. traces/ has configurations,
events.csv, summaries, verdicts, and exit status files, organized as:
- traces/cv/<case>/ and traces/sem/<case>/ for public, tiny, no-work, few-jobs,
  personal, and stress/run1..run5 (with config.cfg, events.csv, summary.txt,
  queue-exit.txt, checker.txt, and checker-exit.txt).
- traces/invalid/<kind>/<mode>/ for capacity-zero, duplicate, missing, and
  noninteger (with config.cfg, rejection.txt, and queue-exit.txt).
- traces/corrupted/<kind>/ for duplicate-enq and wrong-result (with config.cfg,
  events.csv, checker.txt, and checker-exit.txt).
evidence/ holds design.pdf, smoke/race output, dated source checkpoints
under evidence/development/, and the separate mutation investigations under
evidence/investigations/.

elapsed_ms is truncated to whole milliseconds and excludes CSV output.
The schedule, maximum occupancy, and timings may vary. There is no
thread-waiter fairness guarantee. If a Java wait, sleep, or join is
interrupted, the thread restores its interrupt flag and the executable exits
with a diagnostic and nonzero status. Worker failures and thread setup
failures also cause an unsuccessful process exit. There is no attempt
to recover or publish a successful trace after such a failure.
