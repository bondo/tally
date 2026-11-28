# Handoff: M1-101 household reads (branch m1/household-reads-101)

Delete this file in the PR's final commit. Goal, done and next: the PR body (draft PR from this branch).
- Commits: 33b0e97 tests first (red), 3b70c6a implementation, dd9bdab split of the preferences store into M1-132.
- Reads live in `HouseholdDetails`/`FirestoreHouseholdDetails`: detekt TooManyFunctions (11) on FirestoreHouseholds.
- Killing verify.sh mid gate self-test can poison the build cache (a `probe` class in core/domain): `./gradlew --stop`,
  then `:core:domain:clean :core:domain:compileKotlin --no-build-cache`.
- M1-FU depends implicitly on every task since #424: keep its `depends_on` [].
