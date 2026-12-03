---- MODULE Recording ----
EXTENDS Naturals, Sequences, FiniteSets
CONSTANT JoinAcrossCapture, JoinAcrossGap, PublishBeforeCommit, PreserveCaptureAfterFailure
VARIABLES running, capture, generation, pending, committed, indexed, chargedIntervals

vars == <<running, capture, generation, pending, committed, indexed, chargedIntervals>>
None == <<>>
MaxSamples == 2
CaptureIds == 1..3
Sample == [capture: CaptureIds, generation: CaptureIds, afterGap: BOOLEAN]
Positions(rows) == 2..Len(rows)

Intervals(rows) ==
  {i \in Positions(rows) :
       (rows[i-1].capture = rows[i].capture \/ JoinAcrossCapture)
    /\ (~rows[i].afterGap \/ JoinAcrossGap)}

Init ==
  /\ running = TRUE
  /\ capture = 1
  /\ generation = 1
  /\ pending = None
  /\ committed = <<>>
  /\ indexed = <<>>
  /\ chargedIntervals = {}

Observe ==
  /\ running /\ pending = None /\ Len(committed) < MaxSamples
  /\ \E afterGap \in BOOLEAN :
       pending' = <<[capture |-> capture, generation |-> generation, afterGap |-> afterGap]>>
  /\ UNCHANGED <<running, capture, generation, committed, indexed, chargedIntervals>>

CommitSample ==
  /\ pending # None
  /\ committed' = Append(committed, pending[1])
  /\ pending' = None
  /\ UNCHANGED <<running, capture, generation, indexed, chargedIntervals>>

WriteFails ==
  /\ pending # None /\ generation < 3
  /\ pending' = None
  /\ generation' = generation + 1
  /\ capture' = IF PreserveCaptureAfterFailure THEN capture ELSE generation'
  /\ UNCHANGED <<running, committed, indexed, chargedIntervals>>

ProcessStops ==
  /\ running
  /\ running' = FALSE
  /\ pending' = None
  /\ UNCHANGED <<capture, generation, committed, indexed, chargedIntervals>>

ServiceReconnects ==
  /\ ~running /\ generation < 3
  /\ running' = TRUE
  /\ generation' = generation + 1
  /\ capture' = generation'
  /\ UNCHANGED <<pending, committed, indexed, chargedIntervals>>

ReadHistory ==
  /\ LET rows == IF PublishBeforeCommit /\ pending # None
                  THEN Append(committed, pending[1]) ELSE committed
      IN /\ indexed' = rows
         /\ chargedIntervals' = Intervals(rows)
  /\ UNCHANGED <<running, capture, generation, pending, committed>>

Next == Observe \/ CommitSample \/ WriteFails \/ ProcessStops \/ ServiceReconnects \/ ReadHistory

Types ==
  /\ running \in BOOLEAN
  /\ capture \in CaptureIds
  /\ generation \in CaptureIds
  /\ pending \in Seq(Sample) /\ Len(pending) <= 1
  /\ committed \in Seq(Sample) /\ Len(committed) <= MaxSamples
  /\ indexed \in Seq(Sample) /\ Len(indexed) <= MaxSamples
  /\ chargedIntervals \subseteq Positions(indexed)

CommittedOnly ==
  /\ Len(indexed) <= Len(committed)
  /\ \A i \in 1..Len(indexed) : indexed[i] = committed[i]

NoCrossCapture == \A i \in chargedIntervals : indexed[i-1].capture = indexed[i].capture
NoCrossWriteFailure == \A i \in chargedIntervals : indexed[i-1].generation = indexed[i].generation
NoUnobservedTime == \A i \in chargedIntervals : ~indexed[i].afterGap
====


