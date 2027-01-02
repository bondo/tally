# Calls to outside libraries and their real-library tests

The rule is `docs/TESTING.md` section 12: what counts as a real-library test, and what a PR does when there can be none.
A PR that adds a call adds its row here; a PR that adds a missing test names it here.

State on 2026-12-28 (M2-398), from reading production code and test bodies. No coverage was measured, so a row shows that a
named test drives the adapter to a success, not that every SDK line of that adapter ran. **none** = no test found in which
the call succeeds with the real library. Suite **U** = CI job `unit`; **I** = the emulator tests (job `ui-part`), which
`scripts/verify.sh` does not run. Neither shows the call working in the minified release build or against the real project.

## Google sign-in

| Call (adapter) | Real-library success test |
|---|---|
| The account picker, `CredentialManager.getCredential` (`CredentialManagerGoogleCredentials`) | **none**: needs Play services, a Google account and the real web client id (MO-O3 to MO-O5) |
| `CredentialManager.create` (`SessionModule`) | I `CredentialManagerEmulatorTest#creatingTheCredentialManagerSucceeds` (the same call, not through `SessionModule`) |
| `clearCredentialState` at sign-out | I `CredentialManagerEmulatorTest#theSignOutClearOfTheCredentialStateSucceeds` (the library's answer, which the adapter swallows; CI's API 34 runs the platform's provider, so the Play services path of Android 13 and below is not run) |
| Building the request and reading the ID token (`googleid`) | U `CredentialManagerGoogleCredentialsTest#theButtonShowsEveryGoogleAccountAndAnswersThePickedIdToken`; the request is not sent |
| Firebase sign-in with the Google ID token (`FirebaseAuthentication`) | I `SessionEmulatorTest#aGoogleCredentialSignsInWithAVerifiedEmail`, with the emulator's fake token |
| Reauthentication with Google (`FirebaseAccountDeletion`) | I `DeleteAccountEmulatorTest#theFirebaseCallsAnswerPerTheirContract`, with the emulator's fake token |

## Firebase Authentication

| Call | Real-library success test |
|---|---|
| State listener, sign-out, the signed-in profile | I `SessionEmulatorTest#theSessionStateFollowsSignInAndSignOut`, `SessionEmulatorTest#theProfileIsTheSignedInNameAndEmailAndEmptyAfterSignOut` |
| Create account and send the verification email, in the app's language | I `PasswordEmulatorTest#aNewEmailSignsUpSignedInUnverifiedWithOneVerificationEmail` (the email's language is not asserted) |
| Password sign-in | I `PasswordEmulatorTest#aSignUpAndALaterSignInBothTurnTheSessionSignedIn` |
| Password reset email | I `PasswordEmulatorTest#aResetAnswersTheSameAndSendsOnlyToAnAccount` |
| Reload and ID token after the link is opened | I `PasswordEmulatorTest#theGateOpensWhenContinueFindsTheLinkOpened` |
| Password reauthentication and `updatePassword` | I `PasswordEmulatorTest#aChangedPasswordSignsInAndTheOldOneNoLongerDoes` |
| Delete the Auth account | I `DeleteAccountEmulatorTest#theRunAfterACodeDeletesTheSignedInAccountWithNoSignInAskedForAgain` |
| TOTP: start and finish enrolment, read the factor | U `TotpEnrolSdkTest#aCorrectCodeTurnsTheFactorOn` (real SDK, faked server) |
| TOTP: `unenroll` | **none**: the emulator has no TOTP; emulator tests return before the SDK call (M2-397) |
| TOTP: sign in with a code (`resolveSignIn`) | **none**: the resolver is a fake (M2-397) |

## Cloud Firestore

All in suite I, against the Firestore emulator.

| Calls (adapter) | Real-library success test |
|---|---|
| Clear the cache and wait for pending writes at sign-out (`FirestoreSession`) | `SessionEmulatorTest#signOutWithEverythingSentAsksNothingAndKeepsTheServerCopy` |
| Every `runTransaction`, ended at sign-out (`Transactions.kt`) | `EndedTransactionsEmulatorTest#aClearFreesTheThreadsOfTheTransactionsThatReadAndStartsNoneThatWaited`, `SharedListDeleteEmulatorTest#onlineASharedListIsDeletedAlsoRightAfterAnAddAndATickOfThisPhone` |
| `waitForPendingWrites` after a change is queued while something is unsent, to date it for the bar (`FirestoreSession.overdue`) | `SessionEmulatorTest#aChangeKeptFromTheServerTurnsOverdueAndIsNoLongerOnceItIsSent` |
| Minimum version read | `MinVersionEmulatorTest#theMinimumIsReadSignedOutUnderTheProjectRules` |
| Probe listener on the own users doc before a cut read is sent again (`ReadAgain`) | `ListReadBackEmulatorTest#aRenameWhoseReadBackFailsWithoutADenialIsReadBackAgainAndLands` (the first read's failure is injected; the probe is real) |
| Save the name, name listener, rename transaction (profile adapters) | `ProfileEmulatorTest#aNewAccountWithNoUsersDocGetsOneWithTheNameAndNoHousehold`, `ProfileEmulatorTest#theNameStateFollowsTheSignedInUsersDoc`, `RenameEmulatorTest#aMembersRenameSetsTheUsersDocAndTheOwnMemberDocTogether` |
| Account deletion: own lists, own uid on others' items, users doc | `AccountListsEmulatorTest#everyOwnListGoesWithEveryItemOnItAndAFlaggedOneIsFinished`, `AccountListsEmulatorTest#theOwnUidGoesFromOtherPeoplesSharedListsInPagesOfFiveAndNothingElseChanges`, `DeleteAccountEmulatorTest#aCrashAfterTheUsersDocDeleteRunAgainDeletesTheAuthUser` |
| Account deletion: the own logs on others' lists, found and closed (`OwnLogs`) | `OwnLogsEmulatorTest#theOwnLogsAreClosedOnceNoItemHoldsTheUidAndEveryEntryStays` |
| Account deletion: are there other members | `DeleteAccountEmulatorTest#theFirebaseCallsAnswerPerTheirContract` |
| Create, join and leave a household | `HouseholdsEmulatorTest#theCreatorIsTheOwnerAndOnlyMemberAndInvitesToTheHousehold`, `HouseholdsEmulatorTest#aMemberWithMoreThanEightOpenInvitesLeavesWithThemAndTheNameCopyGoes` |
| Invites: create, count, revoke | `InviteCapEmulatorTest#twentyInvitesFillTheWindowTheTwentyFirstIsRefusedAndANewWindowOpensOnceItHasEnded`, `HouseholdsEmulatorTest#aMemberRevokesAndCleansUpTheirOwnInvitesAndTheOwnerAllOfTheHouseholds` |
| Household, members and membership listeners | `HouseholdsEmulatorTest#membersReadTheLiveHouseholdEachReadSavingItsNameAndATombstoneLeavesTheSavedName`, `MemberNamesEmulatorTest#aMemberShowsWithTheServersTimeOfTheirJoin`, `HouseholdsEmulatorTest#theCurrentMembershipIsOneLiveCollectionThroughACreateASignOutAndAnotherUser`, `OpenListHouseholdEmulatorTest#aMemberRemovedWhileAListIsOpenLosesIt` |
| Repairs at start | `HouseholdsEmulatorTest#underATombstoneAMembersStartDeletesTheOwnMemberDocThenClears`, `SelfHealInvitesEmulatorTest#aPlainMembersStartDeletesTheirOpenAndExpiredInvitesThenTheMemberDocThenClears`, `RemoveMemberEmulatorTest#theOwnersStartDeletesMoreMarkersACrashLeftThanOnePage` |
| Remove a member, transfer, delete the household | `RemoveMemberEmulatorTest#theOwnerRemovesAMemberWithTheirInvitesAndTheMarkerGoesAndAgainAfterARejoin`, `RemoveMemberListsEmulatorTest#theRemovalUnsharesTheRemovedMembersListsInPagesThenDeletesTheMarkerAndLeavesTheOthersListsShared`, `TransferOwnershipEmulatorTest#afterATransferTheHouseholdReadsWithTheNewOwnerAndBothRolesAndOnlyTheFormerOwnerMayLeave`, `DeleteHouseholdEmulatorTest#theOwnerDeletesTheHouseholdItsCleanupThenTheOwnersClearAndTheCopyGoWithNoHh06` |
| Create, rename, share and stop sharing a list; overview listeners | `ListsEmulatorTest#aListIsCreatedPrivateWithCountsZeroAndRenamedByUpdatingOnlyItsNameAndUpdatedAt`, `ListsEmulatorTest#theCreatorSharesWithTheirHouseholdOnlineAndStopsSharingAndAMembersStopIsRefusedBeforeAnyWrite`, `ListsEmulatorTest#theOverviewHasOwnListsAndTheHouseholdsSharedOnesWhileInItAndHidesDeletingLists` |
| Delete a list, finish a cut delete | `ListDeleteEmulatorTest#theFlagThenTheItemsInPagesOfFiveThenTheListAndAnUnknownListIsFailed`, `SharedListDeleteEmulatorTest#onlineASharedListIsDeletedAlsoRightAfterAnAddAndATickOfThisPhone`, `ListResumeEmulatorTest#aDeleteWhoseProcessEndedAfterTheFlagOrAfterAPageIsFinishedAtTheNextStart`, `HistoryDeleteEmulatorTest#theCreatorDeletesEveryLogAfterTheItemsTenEntriesAPageAndTheListLast`, `HistoryBudgetEmulatorTest#listsOverTheDaysBudgetStopAlsoInANewProcessAndGoOnTheNextDay` |
| Items: listeners, add, edit, delete, offline | `ItemsEmulatorTest#anAddIsACountedCreateWithItsYearsAndTheOpenListShowsIt`, `ItemsEmulatorTest#anAddOfflineShowsAtOnceIsAnUnsentChangeWhileTheListIsOpenAndIsSentOnReconnect`, `ItemsEmulatorTest#aSaveUpdatesOnlyTheChangedFieldsAndSendsTheFlipAsACountedBatchOfItsOwn`, `CountedItemsEmulatorTest#aDeleteCountsTheHaveTheCopyHeldAndAnswersTheItem` |
| What a screen shows on a full phone, read once from the phone's copy: list, items, order, household, members, overview (`Followed`, `FirestoreItemOrders`, `FirestoreHouseholdDetails`, `FirestoreLists`) | `FullPhoneListenersEmulatorTest#theItemsOfAListLeftAndOpenedOnAFullPhoneComeFromTheCopy`, `FullPhoneListenersEmulatorTest#theOrderOfAListOpenedOnAFullPhoneComesFromTheCopyToo`, `FullPhoneListenersEmulatorTest#theListsLeftAndOpenedOnAFullPhoneComeFromTheCopyAndTheUsersOwnDocIsFollowedToo`, `FullPhoneListenersEmulatorTest#theHouseholdOfAListLeftAndOpenedOnAFullPhoneComesFromTheCopyToo` |
| Read-back after a refused write | `ListReadBackEmulatorTest#aRenameOfANewListFoundByItsReadBackIsToldOfOnceTheListIsDeletedElsewhere` |
| Undo and redo | `ItemStepsEmulatorTest#eachKindOfChangeIsUndoneAndRedoneOnline` |
| Order, pin, archive | `OrderChoiceEmulatorTest#bothPhonesShowEveryItemInMyOrderAndTodaysOrderAndMyOrderAgainAsItWas`, `ItemOrdersEmulatorTest#another_phones_choice_and_move_arrive`, `OrderChoiceEmulatorTest#movesAreTakenBackAndMadeAgainOnline`, `PinnedListsEmulatorTest#aPinAndAnUnpinShowAndReachTheServerAndLeaveTheRestOfTheDoc`, `ArchivedListsEmulatorTest#anArchiveTakesThePinOffAndBringBackDoesNotRestoreIt` |
| The user's own doc on a full phone, read once from the phone's copy (`usersDoc`) | `FullPhoneOwnDocEmulatorTest#theOwnDocComesFromTheCopyOnAFullPhoneAndIsFollowedOnceThereIsRoom` |
| Users doc listener with metadata changes, reporting a write not yet sent (`usersDoc`) | `UsersDocUnsentEmulatorTest#aPinNotSentIsAnUnsentChangeTurnsOverdueAndIsNoLongerOnceSent` |
| Server list ids, export, server copy, former members' uids | `ServerListIdsEmulatorTest#theIdsAreTheOwnListsAndThoseSharedWithTheHousehold`, `ExportEmulatorTest#theSourceReadsOwnAndHouseholdListsOnceEachWithTheirItemsAndNoListBeingDeleted`, `LostAfterRestartEmulatorTest#theServersCopyWaitsForTheQueueAndShowsNoUnsentChange`, `FormerMembersEmulatorTest#aRemovedMembersAndALeaversUidsGoAndACurrentMembersAndTheCreatorsStay` |

## App start: Firebase core, App Check, Crashlytics, tracing

| Call | Real-library success test |
|---|---|
| `FirebaseApp.initializeApp` | I `SignedOutLaunchTest#theAuthInstanceOfTheAppIsTheEmulatorOne` |
| Install the App Check provider factory | U `AppCheckInstallSdkTest#theStartUpInstallsTheFactoryAndTheLibraryTakesItsTokens`, with a test provider; the shipped factories' tokens: see "App Check token" below |
| Debug App Check factory | U `AppCheckModuleTest#debugBuildInstallsTheDebugFactory` (the factory only) |
| App Check token, debug and Play Integrity | **none**: needs the real project, Play and a device; no release unit tests run |
| Crashlytics: collection on or off (`AccountModule`) | U `CrashlyticsSdkTest#turningCollectionOnAndOffIsWhatTheLibraryThenHolds`, `CrashlyticsSdkTest#theStartUpTurnsCollectionOnForAStoredChoice` |
| Crashlytics: delete unsent reports (`AccountModule`) | U `CrashlyticsSdkTest#theStartUpDeletesAReportRecordedWhileCollectionWasOff`, `CrashlyticsSdkTest#turningCollectionOffDeletesAnUnsentReport` |
| Async trace sections (`SectionTracer`, `androidx.tracing`) | U `SectionWiringTest#applicationStartIsTracedOnceAndClosed` |

## Other libraries

| Call | Real-library success test |
|---|---|
| ZXing QR encoding | U `QrMatrixTest#theUriOfTheWireframeRoundTrips` |
| DataStore: minimum version, last opened and filter | U `PreferencesMinVersionStoreTest#aSavedMinimumIsReadBackByANewStore`, `DataStoreLastOpenedStoreTest#aSavedTimeKeepsTheLatestPerList`, `DataStoreLastOpenedStoreTest#everyFilterSurvivesARestartPerList` |
| DataStore: list sort, queued changes, deleted entries, session note | U `DataStoreListSortStoreTest#theChoiceSurvivesARestart`, `DataStoreQueuedChangeStoreTest#everyKindOfChangeSurvivesARestart`, `DataStoreDeletedEntriesTest#theLastSavedDayAndCountSurviveARestart`, `DataStoreSessionNoteStoreTest#everyNoteSurvivesARestartAndIsWhatTheNextChangeStartsFrom` |

Not listed: the Android platform itself (intents, `SharedPreferences`, `ConnectivityManager` and the like), and the
libraries the app is built on (Compose, Hilt, Navigation, lifecycle, activity, core, splash screen, coroutines).
