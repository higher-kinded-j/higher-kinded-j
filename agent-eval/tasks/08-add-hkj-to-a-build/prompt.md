This Gradle project does not use the Higher-Kinded-J library yet, and `League.java` does not compile without it.

Add version @HKJ_VERSION@ of Higher-Kinded-J to the build, in whichever way you judge best. Then implement the two methods of `League` in `src/main/java/com/example/league/League.java`, as their Javadoc describes:

- `awardSquadBonus` with Higher-Kinded-J's Focus DSL, generating the optics it needs from the records with Higher-Kinded-J's annotations, and constructing no `Team` or `Player` yourself;
- `pointsFrom` with Higher-Kinded-J's `VTaskPath`, asking the two scoreboards at the same time, not one after the other. The parallelism must come from Higher-Kinded-J itself, not from threads, executors, futures, timers, a `StructuredTaskScope` or parallel streams of your own, nor from Higher-Kinded-J's future paths, such as `CompletableFuturePath` and `Path.futureAsync`.
