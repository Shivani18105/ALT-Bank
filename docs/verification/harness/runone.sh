#!/bin/bash
# usage: runone.sh <workers>   one fresh database, one JVM, 50,000 transactions
W=$1; cd /home/claude/harness; JARS=$(cat jars.txt)
/home/claude/pgstart.sh altbank_perf_s >/dev/null 2>&1
OUT=/home/claude/bench-runs/w$W; rm -rf $OUT; mkdir -p $OUT
java -Xmx1g -cp "cls:res:/home/claude/stubs_out:$JARS" BenchMain $W 50000 $OUT 32 11000 > $OUT/console.log 2>&1
grep -E "workers=$W " $OUT/console.log | cut -c1-200
