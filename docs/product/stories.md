# Tally user stories (v1)

Status: owner-approved 2026-11-18 (issue #15 comment 6991804241); T2 text size decided (owner, 2026-11-18, issue #15 comment 6991847257) and screen 32a closed (comment 6992107414); recorded in docs/milestones/M1.md section 6.

Task M0.5-01. Status: **owner-approved 2026-11-18** (M0.5-O1, issue #15 comment 6991804241).
Sources: the owner's design-chain decisions Q1-Q5, the answers to OQ-1 to OQ-6 of 2026-11-15 and to OQ-17, OQ-19 and
OQ-23 to OQ-27 and the other answers of 2026-11-16 in section 10 (state issue #15; OQ-23 to OQ-27 follow the sign-in
security review, comment 6927207374), and [the plan](../PLAN.md). Decided questions are in [section 10](#10-decided-questions); anything still unsettled is marked
**OQ-n** and listed in [section 11](#11-open-questions), and nothing here decides it. Later milestones trace their acceptance tests to the story ids below (PLAN section 7).

## How to read this

* **Story ids** are stable and never reused: `START` app start, `AUTH` sign-in and account, `HH` household, `LIST` lists, `ITEM` items,
  `VIS` private and shared, `SYNC` offline and sync, `LANG` language, `THEME` app theme (parked after v1), `PACK` packing lists and `TRIP` trips (both M4,
  section 4.1).
* Each story has a "so that" value and acceptance criteria written as **Given / When / Then**, so a test can check them.
* **Accessibility lines for every START, AUTH and HH screen** (owner decision on #15, comment 7058176190): every
  icon-only button has its own English and Danish label; screen titles are headings; at 200 % font scale in Danish
  nothing is cut off (one light golden per screen). The item-row checkbox label is "I have it: <name>" (Danish
  "Jeg har den: <name>"), one string with a placeholder, so TalkBack tells rows apart (M2 plan L13).
* **Words used:** *user* = a signed-in person. *Household* = a group of users (PLAN section 1). *Household owner* = the
  one member who manages the household. *List creator* = the user who created a list (not the same as household owner).
  *Private list* = only its creator can see it. *Shared list* = every member of the creator's household can see it and
  has the same rights as the creator, except that only the creator can stop sharing it (OQ-2, OQ-3, OQ-4).
  *Leaving and household deletion:* when a member leaves, is removed or deletes their account, the lists they created go
  with them (OQ-5); when the household is deleted, each shared list goes back to its creator as a private list (OQ-17).
  *List type* = chosen when a list is created and not changed in v1 (OQ-32): a *plain list* (the default) or a
  *collection list*. *Item* = one line in a list: in a plain list a name and an "I have it" checkbox; in a collection
  list also an optional release year and an optional re-release year (Q2, OQ-6, list types decided 2026-11-16).
  M4 adds two types (section 4.1): a *packing list*, what I always bring for one kind of journey, with a number on each line and no
  checkbox; and a *trip*, one journey, made from a packing list, with the numbers worked out and a "Packed" checkbox.
* The first use case (Q1): a user keeps a collection checklist, for example which Georg Jensen Christmas mobiles they
  own. They make a collection list, type in the items themselves (name, years) and tick the ones they have. A shopping list is just a shared
  list (Q4).

## 1. App start, sign-in and account

Two sign-in methods in v1: Google (the main one) and email with password (OQ-23). No email-link ("magic link") sign-in
(OQ-27). **Server access:** every Firestore read and write, except a user's own account record, needs a signed-in user whose email is verified
(`email_verified`; Google accounts are verified by Google, password accounts after AUTH-06), invites included. No
security rule may rely on a two-step (MFA) claim: two-step verification (AUTH-09) protects the sign-in, not the rules.
Rules allow and deny tests cover both. Before anyone but the owner installs the app, a privacy text in English and
Danish names Google as processor of email addresses and passwords (OQ-30).

**START-01 Update gate at app start.** As the owner, I want a version that is too old to be told to update, so that
nobody uses a version the data no longer fits (M1-27).
* Given the app starts and its version is below the minimum in the app config document, then it shows a full-screen
  "Update the app" / "Opdater appen" with a button that opens Tally on Google Play (market:// link, the https Play page as fallback), before sign-in, with no way past it
  (wireframe 41). <!-- ac: START-01.1 M1 -->
* Given the version equals or is above the minimum, then the app starts as before (AUTH-02). <!-- ac: START-01.2 M1 -->
* Given I am offline and a minimum was read before, then the app uses that last value. <!-- ac: START-01.3 M1 -->
* Given the minimum cannot be read (offline with no cached value), then the app starts normally: the gate never blocks
  a first offline start. <!-- ac: START-01.4 M1 -->
* Given the app has not yet read a minimum above its version, when it starts, then it may show the home, or sign-in
  when I am signed out, for about one round trip (signed out, about half a second longer) before the "Update the app"
  screen replaces it. <!-- ac: START-01.5 M2 -->
* Given a deletion of my account that is not finished (AUTH-04) and a version below the minimum, when the app starts, then
  "Update the app" shows and not the dialog of the deletion; the deletion goes on after the update. <!-- ac: START-01.6 M2 -->

**AUTH-01 Sign in.** As a new user, I want to sign in with my Google account, or with an email and password if I
prefer, so that my lists follow me to a new phone.
*v1 note (OQ-23 amended 2026-11-23, #15 comment 7110878938; reversed by owner decision 7272832415 item 3 on #431): Google sign-in is on in v1 (M1-154), so the sign-in screen shows the Google button and the Google hint below, and the Google bullets apply. The switch stays a build-time parameter in :app (M1-86, M1-139): `-Ptally.googleSignIn=false` turns it off, and then the screen shows only email and password and the Google button and the Google hint are hidden.*
* Given the app is opened for the first time, when it starts, then it shows the sign-in screen and nothing else. <!-- ac: AUTH-01.1 M1 -->
* Given the sign-in screen, then "Continue with Google" ("Fortsæt med Google") is the first and main button and "Use email and password" is
  the second (OQ-23). <!-- ac: AUTH-01.2 M1 -->
* Given the sign-in screen, when I pick a Google account in the system account picker, then I am signed in and see my
  lists (LIST-01). <!-- ac: AUTH-01.3 M1 -->
* Given I tap "Use email and password", then I can sign in (AUTH-07), create an account (AUTH-05) or reset my password
  (AUTH-08). <!-- ac: AUTH-01.4 M1 -->
* Given I sign in with Google for the first time (no account yet), then I am asked for my name, filled in from my
  Google account, before I see my lists (AUTH-12). <!-- ac: AUTH-01.5 M1 -->
* Given the account picker is open, when I cancel it, then I stay on the sign-in screen and no error is shown. <!-- ac: AUTH-01.6 M1 -->
* Given there is no network, when I try to sign in, then I see a message that the first sign-in needs a connection. <!-- ac: AUTH-01.7 M1 -->

**AUTH-02 Stay signed in.** As a user, I want to stay signed in when I close the app, so that I can open a list at
once.
* Given I am signed in, when I restart the app (also with no network), then I see my lists without signing in again. <!-- ac: AUTH-02.1 M1 -->
* Given my session ended and I did not end it on this phone (for example my password was reset on another one), then the sign-in
  screen says "You were signed out. Sign in again." / "Du er blevet logget ud. Log ind igen." until someone signs in. <!-- ac: AUTH-02.2 M2 -->
* Given that, and changes that the phone had not sent, then it also says "Changes that were not sent are lost." /
  "Ændringer, der ikke var sendt, er gået tabt." <!-- ac: AUTH-02.3 M2 -->

**AUTH-03 Sign out.** As a user, I want to sign out, so that someone else can use this phone without seeing my lists.
* Given I am signed in and the wait for my pending changes finishes (online, everything sent), when I sign out, then I
  see the sign-in screen with no question asked. <!-- ac: AUTH-03.1 M1 -->
* Given the wait for my pending changes does not finish (the app is offline, or it times out), when I choose "Sign
  out", then I am always asked to confirm that changes not yet sent will be lost; "Cancel" keeps me signed in and "Sign
  out anyway" signs me out (M1-14). <!-- ac: AUTH-03.2 M1 -->
* Given that confirmation and an unsent change is known, then it says "Some changes have not been sent yet. If you sign
  out now, they will be lost." / "Nogle ændringer er ikke sendt endnu. Hvis du logger ud nu, går de tabt." (wireframe 39). <!-- ac: AUTH-03.3 M1 -->
* Given that confirmation and no unsent change is known (a write can wait with no screen listening), then it says
  "Changes you made may not have been sent yet. If you sign out now, they may be lost." / "Ændringer, du har lavet, er
  måske ikke sendt endnu. Hvis du logger ud nu, kan de gå tabt." (wireframe 45). <!-- ac: AUTH-03.4 M1 -->
* Given I signed out, when another person signs in on the same phone, then none of my private lists or the lists
  shared with me are shown to them, online or offline (the local copy is removed at sign-out, OQ-13). <!-- ac: AUTH-03.5 M1 -->

**AUTH-04 Delete my account.** As a user, I want to delete my account and my data, so that nothing of mine is kept
(required by Google Play, PLAN section 3.1).
* Given I ask to delete my account, when I confirm, then every list I created (private and shared) with its items and my
  account are deleted, and I see the sign-in screen (OQ-5); members lose the shared lists I created. <!-- ac: AUTH-04.1 M1 -->
* Given I am the household owner and other members remain, when I ask to delete my account, then the app first guides me
  to transfer ownership (HH-06) and deletes nothing until that is done (wireframe 38: "Transfer ownership first",
  with "OK" and "Go to household"). <!-- ac: AUTH-04.2 M1 -->
* Given I am the last member, when I delete my account, then the household is deleted too (my lists are deleted with
  my account, so nothing returns to anyone, OQ-17). <!-- ac: AUTH-04.3 M1 -->
* Given the server demands a recent sign-in, when I confirm, then the app asks me to sign in again with the method I
  used (Google, or my password plus a code if two-step verification is on, AUTH-09) and then continues. <!-- ac: AUTH-04.4 M1 -->
* Given my lists have a history too long to delete in one day, when I delete my account, then my lists are gone for everyone at once, and I see that
  the rest goes on when I open Tally again; the account goes last (owner-approved 2026-12-24, 8029096135). <!-- ac: AUTH-04.5 M3 -->
* Items I added to lists other people created stay in those lists; items others added to my shared lists go with those lists; my name on remaining items is removed (OQ-18).

**AUTH-05 Create an account with email and password.** As a new user without (or not wanting to use) a Google account,
I want to create an account with my email and a password, so that I can use Tally too.
* Given the create-account screen, then it asks for "Your name", my email and a password, and a note says that the
  household sees the name and never the email (AUTH-12). <!-- ac: AUTH-05.1 M1 -->
* Given I leave "Your name" empty or only spaces, when I confirm, then nothing is created and the field shows an error. <!-- ac: AUTH-05.2 M1 -->
* Given I enter a name, a valid email that has no account and a password of at least 12 characters, when I confirm, then the
  account is created, a verification email is sent, and I see the "check your email" screen (AUTH-06). <!-- ac: AUTH-05.3 M1 -->
* Given a password shorter than 12 characters, when I confirm, then nothing is created and the field shows an error;
  there are no other password rules (no required digits, symbols or capitals, OQ-26). <!-- ac: AUTH-05.4 M1 -->
* Given the email is not a valid address, when I confirm, then nothing is created and the field shows an error. <!-- ac: AUTH-05.5 M1 -->
* Given the email already has an account (either method) and the password is not the password of that account, when I confirm, then no second account is created, no email
  is sent, and I see the same "check your email" screen as for a new account (AUTH-10). <!-- ac: AUTH-05.6 M1 -->
* Given there is no network, when I confirm, then I see a message that this needs a connection. <!-- ac: AUTH-05.7 M1 -->
* Given the email already has an account and I enter the password of that account, when I confirm, then no second account is created and
  I am signed in as in AUTH-07.1; if the email is not verified yet, a verification email is sent. A name that is already
  saved stays; the one I typed is saved only when there is none (owner decision 8089093813 on #1589). <!-- ac: AUTH-05.8 M2 -->

**AUTH-06 Verify my email.** As a user who created a password account, I want to confirm my email, so that only the
owner of the address can use the account.
* Given I created an account (AUTH-05), then I see a screen saying a link was sent to my email, with the line "If you
  already have an account with this email, no new email is sent: sign in the way you created it", and the buttons
  "Continue", "Send again" and "Sign out" (wireframe 27). The line is shown to everyone, whether or not the email
  already has an account (AUTH-10). <!-- ac: AUTH-06.1 M1 -->
* Given I opened the link in the email, when I tap "Continue", then I see my lists (or the join screen, HH-03). <!-- ac: AUTH-06.2 M1 -->
* Given the email and the page its link opens, then they are Firebase's defaults, with the email text in English and
  Danish (OQ-29; the same for AUTH-08). <!-- ac: AUTH-06.3 M1 -->
* Given I have not opened the link yet, when I tap "Continue", then I see a message that the email is not verified yet
  and stay on the screen. <!-- ac: AUTH-06.4 M1 -->
* Given I tap "Send again" many times, then I see "Try again later" instead of a new email. <!-- ac: AUTH-06.5 M1 -->
* Given my email is not verified, when I sign in again later, then I see this screen again at every start, and the
  server refuses to read or change any data of mine except my own account record (rules allow and deny tests). <!-- ac: AUTH-06.6 M1 -->
* Given I opened the link in the email but never tapped "Continue", and have used the app online since, when I start it
  with no network, then I see my lists and not this screen. <!-- ac: AUTH-06.7 M2 -->
* Given the account was created but the email could not be sent, when I tap "Send again", then it is sent at once, with no
  "Try again later" (AUTH-06.5 counts only emails that went out). <!-- ac: AUTH-06.8 M2 -->
* Given that, then the screen says "The email could not be sent. Tap Send again." / "E-mailen kunne ikke sendes. Tryk på
  Send igen." and not that a link was sent, until "Send again" has worked or the app is started again. <!-- ac: AUTH-06.9 M2 -->

**AUTH-07 Sign in with email and password.** As a user with a password account, I want to sign in with my email and
password, so that I reach my lists on any phone.
* Given the right email and password, when I confirm, then I see my lists (or the code step if AUTH-09 is on, or the
  verify screen if AUTH-06 is not done). <!-- ac: AUTH-07.1 M1 -->
* Given a wrong email or a wrong password, when I confirm, then I see one message that does not say which one was
  wrong or whether the account exists (OQ-34(c)): "Wrong email or password. If you signed up with Google, use Continue
  with Google." / "Forkert e-mail eller adgangskode. Hvis du oprettede dig med Google, så brug Fortsæt med Google."
  It is the same for every failed sign-in, also for an email that only has a Google account. <!-- ac: AUTH-07.2 M1 -->
* Given many failed attempts, when I try again, then I see "Too many attempts, try again later". <!-- ac: AUTH-07.3 M1 -->
* Given there is no network, when I confirm, then I see a message that the first sign-in needs a connection. <!-- ac: AUTH-07.4 M1 -->
* Given the sign-in worked and the app is still getting ready, then what I typed stays and the button stays off until the next screen
  shows (the same for "Continue with Google" and "Create account"); after a sign-out the form is empty. <!-- ac: AUTH-07.5 M2 -->
* Given I tap "Sign in" or pick a Google account, then "Signing in…" / "Logger ind…" shows until the next screen or an error. <!-- ac: AUTH-07.6 M2 -->

**AUTH-08 Reset my password.** As a user who forgot my password, I want a reset email, so that I can get back in.
* Given I enter an email and confirm, then I always see "If an account exists for this email, we sent an email with a
  link", whether or not an account exists. <!-- ac: AUTH-08.1 M1 -->
* Given I open the link and set a new password of at least 12 characters (OQ-26), then I can sign in with it and the
  old password no longer works. <!-- ac: AUTH-08.2 M1 -->
* Given the link is expired or already used, when I open it, then I see a message saying so and can ask again. <!-- ac: AUTH-08.3 M1 -->
* Given two-step verification is on (AUTH-09), then after a reset I still need a code to sign in. <!-- ac: AUTH-08.4 M2 -->
* Given I typed my email on the sign-in form, when I tap "Forgot password?", then it is filled in there; when I go back, the
  sign-in form has the email I used for the reset. <!-- ac: AUTH-08.5 M2 -->

**AUTH-09 Two-step verification (optional).** Depends on the owner's check that the Identity Platform upgrade needs no
billing (OQ-25 verification). As a password user, I want to add a code from an authenticator app, so that a stolen
password alone is not enough.
* Given I start turning it on, then a warning first says that if I lose the authenticator app I may lose access to
  my account; it does not mention an administrator. There are no backup codes in v1 (OQ-28). <!-- ac: AUTH-09.1 M2 -->
* Given a verified password account, when I turn on two-step verification in Account, then (after a recent sign-in) I
  see, in this order, "Open authenticator app", "Copy key", and a QR code and the key as text for an authenticator app
  on another phone, and it is on only after I enter a correct code. <!-- ac: AUTH-09.2 M2 -->
* Given the setup step, when I tap "Open authenticator app", then the app that answers the link opens with the key; the
  link is opened only on my tap. When no app answers, a message says so and points to "Copy key". When I tap "Copy
  key", the key is on the clipboard, marked sensitive so that the system preview hides it. <!-- ac: AUTH-09.7 M2 -->
* Given I switch to the authenticator app and come back without entering a code, then the setup step still shows the
  same key. <!-- ac: AUTH-09.8 M2 -->
* Given setup had to start over with a new key before I finished it (for example because Android closed Tally), when
  the new key is shown, then a message says that the old entry in the authenticator app no longer works and can be
  deleted. <!-- ac: AUTH-09.9 M2 -->
* Given the setup step, before I turn it on, then it says that if the authenticator app is on this phone, losing the
  phone loses both Tally and the codes, and that there are no backup codes (OQ-28). <!-- ac: AUTH-09.10 M2 -->
* Given it is on, when I sign in with my password (AUTH-07) or sign in again (AUTH-04), then I must also enter a
  6-digit code; a wrong code shows an error, many wrong codes show "try again later". <!-- ac: AUTH-09.3 M2 -->
* Given it is on, when I turn it off (after a recent sign-in with a code), then sign-in needs only my password again. <!-- ac: AUTH-09.4 M2 -->
* Given a Google account, then this is not offered (OQ-24: optional, for password accounts). <!-- ac: AUTH-09.5 M2 -->
* Given I lost the authenticator app, then the second step can only be removed by hand in the Firebase console (OQ-28). <!-- ac: AUTH-09.6 M2 -->

**AUTH-10 Same email, another method.** As a user who signed up one way, I want a clear way back when I use the other
way, so that I never get two accounts or lose my lists.
* Email-enumeration protection is on, so the app cannot tell which method an email used, and no screen or message of
  the app reveals whether an account exists for an email to someone who does not have its password (AUTH-05.8). Whether Firebase's own sign-up service still reports an
  existing email to someone who calls it directly, outside the app, is checked in M1 (OQ-34); if it does, sign-up
  reveals that an account exists to such a caller; the owner accepted that for v1 (OQ-34(d), section 10; App Check,
  M1-26, makes scripted calls harder).
* Given one email with an account (either method) and one without, when I create a password account with each (with a password that is not the one of the existing account), then
  both end on the same "check your email" screen (AUTH-05, AUTH-06) with the same text and buttons, and tapping
  "Continue" (link not opened: "not verified yet") or "Send again" shows the same messages for both; only the email
  without an account gets an account and an email. <!-- ac: AUTH-10.1 M1 -->
* Given I sign in with a password (AUTH-07) or ask for a reset (AUTH-08) for an email, then the messages are the same
  whether or not an account exists and whichever method it uses (what a Google-only email gets: OQ-34(b)). <!-- ac: AUTH-10.2 M1 -->
* Given I sign in with Google and the email already has a password account, then Firebase trusts Google only for
  `@gmail.com` addresses (M1.md, docs-check note 3). For another address the sign-in fails and the sign-in screen shows
  "This email already has an account. Sign in with your email and password." / "Der findes allerede en konto med
  denne e-mail. Log ind med din e-mail og adgangskode." (wireframe 44). What Firebase does for a Gmail address is
  checked in M1 (OQ-34(a)). In every case no lists are lost and no second account is created. <!-- ac: AUTH-10.3 M1 -->
* Given I signed in the way I created the account, then I see my lists as before; adding a second method or changing
  the email comes after v1 (OQ-31). <!-- ac: AUTH-10.4 M1 -->

**AUTH-11 Change my password.** As a password user, I want to change my password, so that I can replace a weak or
leaked one (OQ-31).
* Given a password account, when I choose "Change password" in Account, then I first sign in again (with a code if
  AUTH-09 is on), then enter a new password of at least 12 characters (OQ-26); after that the old one no longer works. <!-- ac: AUTH-11.1 M1 -->
* Given there is no network, then I see "This needs a connection". <!-- ac: AUTH-11.2 M1 -->

**AUTH-12 My name.** As a user, I want the household to see my name and not my email, so that I stay private
(owner decision on #191, 2026-11-19).
* Given I create a password account, then "Your name" is required (AUTH-05). <!-- ac: AUTH-12.1 M1 -->
* Given I sign in with Google for the first time, then I am asked for my name, filled in from my Google account, and I
  must confirm a non-empty name before I see my lists (wireframe 42); an empty name shows the error "Enter your name". <!-- ac: AUTH-12.2 M1 -->
* Given I am signed in with no name saved, when the app starts, then it shows the name step (wireframe 42) before my
  lists; it has no back arrow, and the system Back button leaves the app and saves nothing. <!-- ac: AUTH-12.3 M1 -->
* Given I am signed in, when I choose "Your name" in Account, then I can change it (wireframe 43); the household sees
  the new name. This needs a connection (SYNC-03). <!-- ac: AUTH-12.4 M1 -->
* Given I am in a household, then members see my name and never my email (HH-04); the app never falls back to the
  email. <!-- ac: AUTH-12.5 M1 -->

## 2. Household

**HH-01 Create a household.** As a user, I want to create a household with a name, so that I can share lists with the
people I live with.
* Given I am not in a household, when I enter a name and confirm, then the household exists and I am its household
  owner and only member. <!-- ac: HH-01.1 M1 -->
* Given the name is empty or only spaces, when I confirm, then nothing is created and the name field shows an error. <!-- ac: HH-01.2 M1 -->
* Given I am already in a household, then creating another one is not offered (one household per user, PLAN section 3). <!-- ac: HH-01.3 M1 -->
* A household is not needed to make lists; I need one only to share a list (OQ-1). The app never creates one for me
  (OQ-20).

**HH-02 Invite someone.** As a household member, I want to send an invite link, so that a person can join my household.
* Given I am a member, when I tap "Invite", then the app makes a single-use link and opens the Android share sheet. <!-- ac: HH-02.1 M1 -->
* Given an invite link, then it stops working after 7 days, after one use, or when it is revoked (PLAN section 3.1). <!-- ac: HH-02.2 M1 -->
* Given I created an invite (or I am the household owner), when I revoke it, then the link no longer works. <!-- ac: HH-02.3 M1 -->
* Given the server refuses to make an invite and the invite limit is not the reason, then the app checks its required version again, so an app
  too old for the rules shows "Update the app" (START-01). <!-- ac: HH-02.4 M2 -->
* Given that, and an app that is not too old, then I see "The invite could not be made. Check that your phone's date and time are
  right, then try again." / "Invitationen kunne ikke oprettes. Tjek, at telefonens dato og klokkeslæt er rigtige, og prøv
  igen." <!-- ac: HH-02.5 M2 -->

**HH-03 Join a household.** As an invited person, I want to open the link and join, so that I see the household's shared
lists.
* Given the app is not installed, when I open the link, then a web page tells me to install Tally and then tap the
  link again (OQ-21). <!-- ac: HH-03.1 M1 -->
* Given I open a valid link and I am not signed in, when the app opens, then I sign in first (AUTH-01), or create an
  account and verify my email (AUTH-05, AUTH-06), and then see the join screen. <!-- ac: HH-03.2 M1 -->
* Given my email is not verified, then the server refuses to read the invite (rules allow and deny tests). <!-- ac: HH-03.3 M1 -->
* Given the join screen shows the household's name, when I confirm, then I am a member and see its shared lists. <!-- ac: HH-03.4 M1 -->
* Given the link is expired, used or revoked, when I open it, then I see a message saying so and join nothing. <!-- ac: HH-03.5 M1 -->
* Given I am already in another household, when I open a link, then the app tells me to leave that household first. <!-- ac: HH-03.6 M1 -->
* Given there is no network, when I confirm, then I see a message that joining needs a connection. <!-- ac: HH-03.7 M1 -->
* Given Tally is already open, when I tap an invite link in another app, then the join screen shows in the Tally that is open, and
  Back never leads to a second copy of the app. <!-- ac: HH-03.8 M2 -->

**HH-04 See who is in my household.** As a member, I want to see the members, so that I know who can see my shared lists.
* Given I am a member, when I open the household screen, then I see each member's display name and who is the household owner, and never an email address (AUTH-12). <!-- ac: HH-04.1 M1 -->

**HH-05 Leave a household.** As a member who is not the household owner, I want to leave, so that I stop sharing.
* Given I confirm leaving, then I no longer see lists other members shared, and my open invites are deleted. <!-- ac: HH-05.1 M1 -->
* Given I confirm leaving, then every list I created goes with me: it stays mine and is private to me, and the other
  members lose the lists I had shared (OQ-5). The confirmation says so and offers "Cancel" and "Leave" (wireframe 34).
  (Household deletion works differently: HH-06.) <!-- ac: HH-05.2 M1 -->
* Given I added items to lists other members created, then those items stay in those lists, and the data keeps no name or account id for the adder once a member has opened the list
  (on a long list the app needs a while, HH-05.4; no adder is shown in v1; OQ-18, M2 plan Q1 A and Q2 A). <!-- ac: HH-05.3 M2 -->
* Given a list with many such items, when a member opens it and leaves it again, then the app goes on taking the account ids off for as long as
  it runs; what a closed app has left goes when a member next opens the list (owner decision 8103932019 on #1704). <!-- ac: HH-05.4 M2 -->

**HH-06 Manage the household (household owner).** As the household owner, I want to remove a member, hand over
ownership or delete the household, so that the household stays under control.
* Given I remove a member, then they lose access to the lists others shared, their open invites stop working, and the
  lists they created go with them as in HH-05, so the other members lose the lists they had shared (OQ-5); items they
  added to other members' lists stay, as in HH-05 (OQ-18). <!-- ac: HH-06.1 M1 -->
* Given I choose "Remove from household" for a member, then I am asked to confirm, and the confirmation says that
  the lists they created go with them (wireframe 35). <!-- ac: HH-06.2 M1 -->
* Given I transfer ownership to another member, then I am asked to confirm (wireframe 36), and then that member is the
  household owner and I am a plain member. <!-- ac: HH-06.3 M1 -->
* Given I choose to delete the household, then I am asked to confirm, and the confirmation says that shared lists go
  back to their creators and that the household cannot be restored (wireframe 37). <!-- ac: HH-06.4 M1 -->
* Given I confirm, then no one is a member any more and the household cannot be restored (PLAN section 3.1, soft delete
  then cleanup). <!-- ac: HH-06.5 M1 -->
* Given the household is deleted, then every list that was shared with it goes back to being private to its creator,
  with all its items, and every private list stays as it was: nothing is lost (OQ-17). <!-- ac: HH-06.6 M2 -->
* Given a list I created went back to private because the household was deleted, when I next open the app, then I see
  a dialog I must acknowledge saying that the household was deleted and my shared lists are private again; I can share them again once I am in a
  household (VIS-02). The owner who deleted the household sees no such dialog (owner decision, #15 comment 7021901747). <!-- ac: HH-06.7 M1 -->
* Given the household owner removed me, when I next open the app, then I see a dialog I must acknowledge: "You were
  removed from the household" / "Du er fjernet fra husstanden", saying that the lists I created will stay with me and
  stay private, and that I will no longer see lists others shared (wireframe 40, M1-21). <!-- ac: HH-06.8 M1 -->
* Given the household is deleted, then a former member cannot read or change a list that someone else created and had
  shared with it, and the creator still can (rules allow and deny tests). <!-- ac: HH-06.9 M2 -->
* Given I was removed or the household was deleted, when I next open the app, then the home may show first, and the
  dialog appears over it once the server has answered. <!-- ac: HH-06.10 M2 -->

## 3. Lists

**LIST-01 See my lists.** As a user, I want one screen with all lists I can see, so that I find a list quickly.
* Given I am signed in, when I open the app, then I see my private lists and the lists shared with my household, except
  those I archived (LIST-06.2). <!-- ac: LIST-01.1 M2 -->
* Given a list in that screen, then it shows its name and whether it is private or shared; a shared list created by
  someone else also shows the creator's display name. <!-- ac: LIST-01.2 M2 -->
* Given I have no lists, then I see an empty state that explains lists and offers "Create list". It does not show while the
  server has not yet answered and this phone holds none of my lists (LIST-01.16). <!-- ac: LIST-01.3 M2 -->
* Given my lists, then the most recently used is first ("used" = last opened by me, kept on the device only; lists never opened on this device follow their last change: OQ-35), and each shows its progress as
  small text under its name, for example "12 of 30" (OQ-8, OQ-9). Pinned lists come before this order (LIST-05.1). There is no search in v1. <!-- ac: LIST-01.4 M2 -->
* Given a list in that screen, when I tap it, then it opens, and Back returns to the Lists screen. <!-- ac: LIST-01.5 M2 -->
* Given the Lists screen, then its top bar has a sort menu with two choices, "Last opened" (the default, LIST-01.4) and
  "Name"; the current choice is marked. <!-- ac: LIST-01.6 M2 -->
* Given I choose "Name", then the lists are sorted by name with the item-name rule of ITEM-05.1 (case ignored, æ, ø
  and å after z, in that order, and numbers in names as numbers: OQ-33); lists whose names are equal under that rule keep a fixed order. Opening a list
  does not move it. My choice is kept on this device only (not synced, not in the household), survives a restart, and
  is not deleted at sign-out; with no choice stored the order is "Last opened" (OQ-8, issue #966). Pinned lists come
  first also when sorted by name (LIST-05.1). <!-- ac: LIST-01.7 M2 -->
* Given a list whose stored schemaVersion is newer than this app knows, then it opens read-only: every edit control is
  hidden or disabled, the screen says "Update the app to edit this list" with the Play link, the Lists screen marks it
  read-only, and no write to it is sent (rename, delete, share, stop sharing, add, edit, remove, check), nor one that the app makes by itself when the list is opened; a list at the
  known, an older or no version keeps every control (owner decision 7578582042). A read-only list can still be pinned
  and unpinned, archived and brought back, as that writes nothing to the list (LIST-05, LIST-06). <!-- ac: LIST-01.8 M2 -->
* Given my own lists or the lists shared with my household could not be read, and the other read gives at least one list,
  then those lists show, with a notice above them: "Some lists could not be loaded", with a "Try again" button (issue
  #1284; owner decision 8038508439). <!-- ac: LIST-01.9 M2 -->
* Given that notice, when I tap "Try again", then the lists are read again and the button cannot be tapped until there is
  an answer, or for 10 seconds at most; if the server answers both reads, the notice goes and all my lists show; if not,
  and there is still a list to show, the notice stays and the button works again (with no list left, LIST-01.13).
  The button stays off for at least one second, and without a network it works again after that second. <!-- ac: LIST-01.10 M2 -->
* Given that notice, when the server answers a later read without my tapping (for example when I come back to the app
  after more than a few seconds away), then the notice goes away by itself. <!-- ac: LIST-01.11 M2 -->
* Given no read has failed, when there is no network and the lists shown are what the phone holds, then there is no
  notice, however old they are. <!-- ac: LIST-01.12 M2 -->
* Given a read failed and there is no list to show, then the screen says "Could not read your lists. Try again." with a
  "Try again" button instead: not the empty state of LIST-01.3, and not the notice. <!-- ac: LIST-01.13 M2 -->
* Given TalkBack, then the notice is read out when it appears and again when a "Try again" ends without success, and
  "Try again" is announced as a button, unavailable while it retries. <!-- ac: LIST-01.14 M2 -->
* Given the server refuses to read the household's lists, when I have been removed from the household or it has been
  deleted, then there is no notice and only the dialog of HH-06.7 or HH-06.8: the notice waits for the membership check
  of HH-06.10, and shows if that check fails or finds nothing. <!-- ac: LIST-01.15 M2 -->
* Given the server has not yet answered about my lists and this phone holds none of them, archived ones included (for example a new phone whose
  connection dropped, or is open but silent), then the screen does not say that I have no lists and does not stay blank:
  after at most a short wait it says that no lists are on this phone yet and that Tally looks again when I am online, in
  words that also suit someone who has none. "Create list" still works (SYNC-01.2), and when the answer comes, the screen
  shows my lists, or the empty state of LIST-01.3 if I have none. <!-- ac: LIST-01.16 M2 -->

**LIST-02 Create a list.** As a user, I want to create a list with a name and a type, so that I can start collecting
items.
* Given I enter a name and confirm, then the list exists, is **private** (Q3), is a plain list unless I chose
  "Collection" (M4: also "Packing list", PACK-01.1; the fourth type, "Trip", creates nothing yet
  but opens "Start a trip", as the button on an open packing list does, TRIP-01.1), and opens empty. <!-- ac: LIST-02.1 M2 -->
* Given I created a list, then its type cannot be changed afterwards (OQ-32). <!-- ac: LIST-02.2 M2 -->
* Given the name is empty or only spaces, when I confirm, then no list is created and the field shows an error (M4: with
  "Trip" chosen, "Next" goes on without a name, and "Start a trip" asks for it, TRIP-01.5). <!-- ac: LIST-02.3 M2 -->
* Given a name with spaces at the start or end, when I confirm, then they are removed. <!-- ac: LIST-02.4 M2 -->
* Given I typed the name, when I press "Done" on the keyboard, then the keyboard closes and nothing is created, so that I can still
  choose the type; only "Create" makes the list. <!-- ac: LIST-02.5 M2 -->

**LIST-03 Rename a list.** As a user who can see a list, I want to rename it, so that the name stays right.
* Given I created the list, or it is shared with me (OQ-2, OQ-3), when I change the name and confirm, then the new name
  is shown everywhere, also to members if the list is shared. <!-- ac: LIST-03.1 M2 -->
* Given the new name is empty, when I confirm, then the old name is kept and the field shows an error. <!-- ac: LIST-03.2 M2 -->

**LIST-04 Delete a list.** As a user who can see a list, I want to delete it when it is no longer needed, so that my
lists stay tidy.
* Given I created the list or it is shared with me (OQ-2, OQ-3), when I delete it, then I am first asked to confirm, with
  the list's name and its number of items (OQ-10); when I confirm, the list and all its items are gone, also for
  members if it was shared (a shared list needs a connection, LIST-04.3). <!-- ac: LIST-04.1 M2 -->
* Given I cancel, then nothing changes. <!-- ac: LIST-04.2 M2 -->
* Given a shared list, whether I created it or it is shared with me, and no network, also one that drops as I confirm,
  when I confirm deleting it, then I see "This needs a connection", and a delete that did not reach the server is not
  kept on the phone and sent later, so that what others added meanwhile is not lost (owner decision 8087044782). <!-- ac: LIST-04.3 M2 -->
* Given a private list and no network, when I confirm deleting it, then it is gone at once, and it is deleted on the
  server when the network returns. <!-- ac: LIST-04.4 M2 -->

**LIST-05 Pin a list.** As a user, I want the lists I use most at the top, so that I find them at once.
* Given a list I can see, when I choose "Pin list" in its menu, then its row has a pin and comes before every list that is
  not pinned, in both sort orders; pinned lists are in the chosen order among themselves. <!-- ac: LIST-05.1 M2 -->
* Given a pinned list, when I choose "Unpin list", then it is back in its usual place. <!-- ac: LIST-05.2 M2 -->
* Given I pin a shared list, then nothing changes for the others, and the server refuses to show or change my pins for
  anyone but me. <!-- ac: LIST-05.3 M2 -->
* Given I sign in on another phone, then my pins are there. <!-- ac: LIST-05.4 M2 -->
* Given no network, when I pin or unpin, then it shows at once and is sent later. <!-- ac: LIST-05.5 M2 -->
* Given a pinned list that is no longer shared with me, then it is gone from my lists; shared again, it is pinned
  again. <!-- ac: LIST-05.6 M2 -->
* Given 500 pinned lists, when I pin one more, then a message says that no more can be pinned and nothing changes.
  <!-- ac: LIST-05.7 M2 -->

**LIST-06 Archive a list.** As a user, I want to put away a list I am done with, so that my Lists screen stays short and
nothing is lost.
* Given a list I can see, when I choose "Archive list" in its menu, then I am back on the Lists screen without it, a
  message says where it is, and nothing changes for the others; no confirmation is asked. <!-- ac: LIST-06.1 M2 -->
* Given archived lists, then the last row of the Lists screen says "Archived" with their number and opens them in the
  chosen order. With a type filter on (LIST-07), only those of that type are counted and shown, and the screen it opens
  has the filter's chip on top (LIST-07.2). With none to count there is no such row, and with all lists archived it is
  the only row (owner decision 8133499865). <!-- ac: LIST-06.2 M2 -->
* Given an archived list, when I open it, then I can do everything I can on any list except pin it, and a change by
  someone else leaves it archived. <!-- ac: LIST-06.3 M2 -->
* Given an archived list, when I choose "Bring back" in its menu, then I stay in the open list, a message confirms it,
  and it is on the Lists screen again, not pinned (archiving removed the pin). When the Archived screen has no list of
  the shown type left, for whatever reason, it closes to the Lists screen. <!-- ac: LIST-06.4 M2 -->
* Given I export my lists, then the archived ones are in the file. <!-- ac: LIST-06.5 M2 -->
* Given I archive or bring back a list, then, as for pins, it is there on another phone (LIST-05.4), works without a
  network and is sent later (LIST-05.5), and past 500 archived lists a message says that no more can be archived and
  nothing changes (LIST-05.7); the server
  refuses to show or change which lists I archived for anyone but me (LIST-05.3). <!-- ac: LIST-06.6 M2 -->

**LIST-07 Show one type of list.** As a user with many lists, I want to see only one type, so that I find a list quickly.
* Given the sort menu, when I choose "Plain lists" or "Collections", then only lists of that type are shown, in the
  chosen order with pinned ones first, and a chip says which type. <!-- ac: LIST-07.1 M2 -->
* Given a filter is on, when I tap the chip or choose "All types", then all lists are shown. <!-- ac: LIST-07.2 M2 -->
* Given I restart the app, then the filter is as I left it; it is kept on this phone only, is not deleted at sign-out, and
  with no choice stored all types are shown. <!-- ac: LIST-07.3 M2 -->
* Given no list of the chosen type, then a message says so and offers "Show all". <!-- ac: LIST-07.4 M2 -->
* Given a filter is on, when I create a list of another type, then the filter is off and the new list is on the Lists
  screen. <!-- ac: LIST-07.5 M2 -->
* Given the Lists screen, when I open the sort menu, then "Packing lists" and "Trips" are among the types to choose. <!-- ac: LIST-07.6 M4 -->

**LIST-08 See what changed in a list** *(draft for M3, not owner-approved: M3-O9; docs/milestones/M3.md H17 to H22)*. As a user, I want to see who changed what in a list,
so that I know why something is there, gone or checked (owner, 8038637539).
* Given a list I can see, when I open its log of changes, then I see its changes, newest first, each with who made it, what it was and when: an item added,
  renamed (with the old and the new name), changed in a year, checked, unchecked or removed, and the list renamed. An item moved in "My order" is not in the log. <!-- ac: LIST-08.1 M3 -->
* Given an item was renamed or removed later, then each earlier change still names it as it was called for the person who made that change. <!-- ac: LIST-08.2 M3 -->
* Given a shared list, then my own changes say "You" and the others' the name my household sees, except those of LIST-08.8; two people's changes are in one order, by time. <!-- ac: LIST-08.3 M3 -->
* Given someone used "Undo" or "Redo", then that is a line of its own, marked as one, and the change it took back stays in the log; the log itself has no "Undo" and
  changes nothing. <!-- ac: LIST-08.4 M3 -->
* Given one person checked three or more items in a row on one day, with no other change shown between them, then one line names the first three and says how many, once all of them are loaded, and a tap shows
  them all; the same for unchecking, adding and removing. <!-- ac: LIST-08.5 M3 -->
* Given more than 20 changes, when I tap "Show older", then the next ones are added, 20 at a time, down to the first one; below that the log says from which date it starts, that
  nothing older was recorded, and that changes made in an older version of Tally can be missing. <!-- ac: LIST-08.6 M3 -->
* Given a list was shared, then the other members see only changes since then, and when changes were recorded before the share the log says so with its date; its creator also sees the earlier ones, their own and
  from an earlier sharing the others' without a name, below a line that says only they can see those. <!-- ac: LIST-08.7 M3 -->
* Given someone has left the household, was removed or deleted their account, or the list stopped being shared or its household was deleted, then the changes of that person, or of everyone but
  the creator, stay in the log without a name, from that moment on, also after they come back or the list is shared again; many checks in a row (LIST-08.5) are one line there too (owner, 8046639211). <!-- ac: LIST-08.8 M3 -->
* Given there is no network, then I see the changes my phone holds, my own unsent ones too, first and without a time until they are sent, and that some may be missing; when it holds none, the log says that it needs a
  connection. <!-- ac: LIST-08.9 M3 -->
* Given a list without recorded changes, then the log says so. <!-- ac: LIST-08.10 M3 -->
* Given a list that is read-only for this app version (LIST-01.8), then I can still open its log. <!-- ac: LIST-08.11 M3 -->
* Given a network, when the changes cannot be read, then the log says so and I can try again; it never says then that there are none, and changes already on the screen stay. <!-- ac: LIST-08.12 M3 -->

## 4. Items

**ITEM-01 Add an item.** As a user, I want to add an item with a name (and its years in a collection list), so that
my list holds what I collect.
* Given an open list I can see (mine, or shared with me: OQ-3), when I enter a name and confirm, then the item is in
  the list and not checked, unless I ticked "I have it" on the sheet (ITEM-01.10). <!-- ac: ITEM-01.1 M2 -->
* Given a plain list, then the input asks only for a name; there are no year fields. <!-- ac: ITEM-01.2 M2 -->
* Given a collection list, then the release year and the re-release year are optional (OQ-6), with the rules below. <!-- ac: ITEM-01.3 M2 -->
* Given the name is empty, when I confirm, then no item is added. <!-- ac: ITEM-01.4 M2 -->
* Given a release year or a re-release year, then it is a whole number from 1900 to the current year plus 50; any other
  value is refused with an error (OQ-6). <!-- ac: ITEM-01.5 M2 -->
* Given only a re-release year, or only a release year, when I confirm, then the item is saved with just that year. <!-- ac: ITEM-01.6 M2 -->
* Given a re-release year earlier than the release year, when I confirm, then the item is saved: the two years have no
  rule between them, each only has to be in the valid range (OQ-19). <!-- ac: ITEM-01.7 M2 -->
* Given I add several items in a row, then the input stays open for the next item. <!-- ac: ITEM-01.8 M2 -->
* Given an item with that name is already in the list, when I add another with the same name, then it is saved; a quiet hint ("Already in this list") shows while typing (OQ-11). <!-- ac: ITEM-01.9 M2 -->
* Given the add sheet, then it has the "I have it" box (ITEM-04.4), unchecked; when I add an item with it ticked, then the
  item is saved as checked and counts in the list's progress, and the box is unchecked again for the next item while the
  sheet stays open (ITEM-01.8). <!-- ac: ITEM-01.10 M2 -->

**ITEM-02 Edit an item.** As a user, I want to fix an item's name (or years), so that a typo doesn't stay.
* Given an item, when I change its name, or in a collection list its release year or re-release year (same rules as
  ITEM-01), and confirm, then the change is saved and shown (also to members). <!-- ac: ITEM-02.1 M2 -->
* Given I clear the name, when I confirm, then the old name is kept and an error is shown. <!-- ac: ITEM-02.2 M2 -->
* Given an item in a collection list, when I clear a year and confirm, then the item has no such year. <!-- ac: ITEM-02.3 M2 -->

**ITEM-03 Remove an item.** As a user, I want to remove an item, so that the list only holds what I want.
* Given an item, when I remove it, then it is gone at once with no confirmation, and "Undo" shows in a snackbar that stays until I act, dismiss it or leave the list
  (OQ-10, OQ-39); when I tap "Undo", the item is back as it was. <!-- ac: ITEM-03.1 M2 -->
* Given the item has a long name, then the message about its removal takes at most three lines, also with large text: the name is shortened in the
  middle, and "removed", "Undo" and the close button still show; TalkBack reads the whole name. <!-- ac: ITEM-03.2 M2 -->

**ITEM-04 Check off what I have.** As a collector, I want to tick "I have it" on an item, so that I can see what I own
and what I still miss.
* Given an unchecked item, when I tap its checkbox, then it is checked; tapping again unchecks it. <!-- ac: ITEM-04.1 M2 -->
* Given I check an item, when I reopen the app (also offline), then it is still checked. <!-- ac: ITEM-04.2 M2 -->
* Given an item is checked, then it stays in its place in the order. <!-- ac: ITEM-04.3 M2 -->
* Given any list, then the checkbox is called "I have it" (Danish "Jeg har den") in v1 (OQ-7; on a trip, M4: TRIP-02.1). <!-- ac: ITEM-04.4 M2 -->

**ITEM-05 See what a list contains.** As a user, I want to see every item of a list with its check state (and years),
so that I know at a glance what I have.
* Given an open plain list sorted by name, then each item shows its name and whether it is checked, sorted by name,
  ignoring case, with æ, ø and å after z, in that order, and with a run of the digits 0 to 9 compared as one number, so
  "Bind 2" comes before "Bind 10" (OQ-33). Items whose names are equal under this rule ("Bind 2" and "Bind 02" are) keep
  the order they were added in, oldest first. <!-- ac: ITEM-05.1 M2 -->
* Given an open collection list sorted by release year, then each item also shows its release year and re-release year (each only
  if set), sorted by release year, oldest year first, with items without a release year last (OQ-33); items with the same
  release year (or both without one) are sorted by name with the same rule as plain lists (numbers as numbers), and then oldest added
  first. The re-release year does not change the order. <!-- ac: ITEM-05.2 M2 -->
* Given an open list, then its progress shows at the top, for example "12 of 30" (OQ-9; packing lists and trips, M4: PACK-01.1, TRIP-02.1). <!-- ac: ITEM-05.3 M2 -->
* Given a list with 30 or more items, then all can be reached by scrolling, and no name or year is cut off at the
  default font size in English or Danish. <!-- ac: ITEM-05.4 M2 -->
* Given an empty list, then I see an empty state that offers "Add item". <!-- ac: ITEM-05.5 M2 -->
* Given I turn on "Missing" or "Have" on a list with items, then only its unchecked or only its checked items are
  shown; turning one on turns the other off, and tapping the active one shows everything. The progress still counts the
  whole list, a result with nothing in it says so, and the list opens the way I left it, on this phone only (OQ-8,
  owner decisions 7960339699 item 2 and 7960457991 item 2; a row just checked or unchecked stays briefly, ITEM-05.8). There is no search in v1. (Packing lists and trips, M4: PACK-01.1, TRIP-02.7.) <!-- ac: ITEM-05.6 M2 -->
* Given "Missing" or "Have" is on, when I check or uncheck an item so that the filter would hide it, then its row stays
  in its place, showing its new state, until 2 seconds after my last tap on a box; each further tap starts the 2 seconds
  again, and then all such rows leave together. The progress counts each tap at once. Choosing another filter or leaving
  the list ends the wait (owner decision 8087044782). <!-- ac: ITEM-05.8 M2 -->
* Given "Missing" or "Have" is on, when I add an item that the filter would hide (under "Have" one without "I have it",
  under "Missing" one with it, ITEM-01.10), then the filter is off and the new item is in the list, as for the type filter
  (LIST-07.5); an item that the filter shows leaves it on. <!-- ac: ITEM-05.9 M2 -->
* Given any open list, with or without items, then the line under its name starts with its type, an icon and the word
  "Collection" or "Plain list", before the progress and who can see it; the line wraps between these parts when it is
  too long, and no part is cut off (owner decision 7959970721). <!-- ac: ITEM-05.7 M2 -->
* Given a list whose items are not on this phone yet, when I open it from the Lists screen, then its name shows at once. <!-- ac: ITEM-05.10 M2 -->
* Given that and a connection, when the items have not come after a second, then the screen says "Fetching the items…" / "Henter tingene…" until they
  show or the connection is lost. <!-- ac: ITEM-05.11 M2 -->

**ITEM-06 Undo my changes** *(M3, owner-approved 2026-12-24, 8029096135; docs/milestones/M3.md)*. As a user, I want to take back my own changes in a
list one at a time, so that a wrong tap or edit never costs me anything (owner, 7960339699 and 7960457991).
* Given I added, edited, checked, unchecked or removed an item, when I tap "Undo", then that change is taken back, and a message
  says what was undone. <!-- ac: ITEM-06.1 M3 -->
* Given several changes of mine, also from before I closed the app or on another phone, when I tap "Undo" again and again, then they
  are taken back one at a time, newest first, with no limit on the number of steps. <!-- ac: ITEM-06.2 M3 -->
* Given a shared list, when I tap "Undo", then only my own newest change is taken back, never someone else's. When someone else
  has since changed the same name, year or check, or an item I added, that part stays as it is. Changes of mine with nothing left to take back are passed over:
  the same tap takes back the newest one that can be, and one message says both (owner, 8087500540; the words: M3-O13, 8103884923). Their change to another part does not stop my Undo. <!-- ac: ITEM-06.3 M3 -->
* Given I have nothing to undo, then "Undo" is shown but off. <!-- ac: ITEM-06.4 M3 -->
* Given there is no network, when I tap "Undo", then it works at once on the changes my phone holds, and it is sent when the
  network returns; when the phone cannot tell whether someone else changed the same thing, nothing changes and a message says it needs a connection. <!-- ac: ITEM-06.5 M3 -->
* Given I share a private list, then I can still undo what I did before, without being asked first, and everyone sees the result: an
  item I had removed comes back on the shared list (owner, 7972141982). The server never shows the other members the earlier changes themselves (rules tests). <!-- ac: ITEM-06.6 M3 -->
* Given I undo a removal, then the item is back with its name, years, check and place, and the progress counts it. <!-- ac: ITEM-06.7 M3 -->
* Given the list is full (2,000 items), when I undo a removal, then nothing changes and I see that the list is full. <!-- ac: ITEM-06.8 M3 -->
* Given a list that is read-only for this app version (LIST-01.8), then "Undo" and "Redo" are not offered. <!-- ac: ITEM-06.9 M3 -->
* Given a list is deleted, then its history is deleted too, and the deletion itself cannot be undone (LIST-04). <!-- ac: ITEM-06.10 M3 -->
* Given I renamed a list, when I tap "Undo", then it has its old name again. Sharing and stopping a share are never undone this
  way. <!-- ac: ITEM-06.11 M3 -->
* Given I leave the household, am removed, delete my account, or a list stops being shared with me, then I can no longer undo what I did in that list, and my account id is taken off my
  changes there, at the latest when someone next opens the list (on a long list the app needs a while, HH-05.4; if I am back by then: when I open it); the changes stay without a name (owner, 8046639211). If I come back, my history starts again. <!-- ac: ITEM-06.12 M3 -->

**ITEM-07 Redo** *(M3, owner-approved 2026-12-24, 8029096135)*. As a user, I want to put back what I undid, so that I can go too far without worry.
* Given I undid a change, when I tap "Redo", then the change is back, and a message says what was redone. <!-- ac: ITEM-07.1 M3 -->
* Given I undid several changes, when I tap "Redo" again and again, then they come back in the opposite order. <!-- ac: ITEM-07.2 M3 -->
* Given I undid a change, when I then make a new change, then "Redo" is off; when someone else changes another item, then I can
  still redo mine. <!-- ac: ITEM-07.3 M3 -->
* Given I have nothing to redo, then "Redo" is shown but off. <!-- ac: ITEM-07.4 M3 -->

**ITEM-08 Put the items in my own order** *(owner-approved: M2-O5, 8062555976; docs/milestones/M2.md section 9; 8038637539 and 8046638875)*. As a household member, I want to arrange a list by hand,
so that it follows the shop or our own ranking.
* Given a list where nobody has chosen an order, then it is sorted by name, or by release year in a collection. <!-- ac: ITEM-08.1 M2 -->
* Given any list, when someone who can change it chooses "My order" under "Sort order" in the list's menu, then everyone who can see it sees the items in My order, the first time in the order the list had just then, hidden items too. <!-- ac: ITEM-08.2 M2 -->
* Given a list in My order, when someone chooses "By name" or "By release year", then everyone sees that order, and My order is as it was when it is chosen again. <!-- ac: ITEM-08.3 M2 -->
* Given My order, when I drag an item by its handle, then it stays where I drop it, for everyone, and no other item changes its order. <!-- ac: ITEM-08.4 M2 -->
* Given My order, then I can move an item without dragging: to the top, up, down or to the bottom, from the handle's menu and as TalkBack and switch actions; a move that is not possible is not offered, and with only one row shown there is no handle. <!-- ac: ITEM-08.5 M2 -->
* Given My order, when an item is added, also by an older app version, then it is last. <!-- ac: ITEM-08.6 M2 -->
* Given My order, when an item is renamed, checked, or removed and brought back with Undo, then it keeps its place. <!-- ac: ITEM-08.7 M2 -->
* Given no network, when I choose an order or move an item, then it shows at once and is sent later. Only the first choice of My order on a phone that does not hold the whole list changes nothing and says that it needs a connection. <!-- ac: ITEM-08.8 M2 -->
* Given two people move items at the same time, then both moves count, and for the same item the last one to arrive. <!-- ac: ITEM-08.9 M2 -->
* Given "Missing" or "Have" is on, when I move an item, then it is next to the items I see there, and the hidden ones keep their order. <!-- ac: ITEM-08.10 M2 -->
* Given a list that is read-only for this app version (LIST-01.8), then it is shown in My order, and neither the choice nor the handles are offered. <!-- ac: ITEM-08.11 M2 -->
* Given someone who cannot see the list, then the server refuses to show them its order or let them change it. <!-- ac: ITEM-08.12 M2 -->
* Given a list in My order, when I export my lists, then its items are in that order in the file. <!-- ac: ITEM-08.13 M2 -->
* Given a list in My order is deleted, then its order is deleted too. <!-- ac: ITEM-08.14 M2 -->
* Given I moved an item, when I tap "Undo" while the list is open, then it is back where it was, unless its place has changed or the item is gone since, which a message says; "Redo" moves it again. <!-- ac: ITEM-08.15 M3 -->
* Given I closed the app or use another phone, then Undo still takes my moves back (ITEM-06.2). <!-- ac: ITEM-08.16 M3 -->

### 4.1 Packing lists and trips (M4)

*Owner-approved 2026-12-26 (M4-O2, comment 8104247596 on issue 1704). Source: the [M4 plan](../milestones/M4.md) with the owner's answers of 2026-12-23 (its section 5). Undo and Redo (ITEM-06, ITEM-07)
are written as M3 plans them; M4-04.1 checks these stories against M3 when it is done.*

**PACK-01 Write a packing list.** As someone who travels, I want to write once what I always bring, so that I don't start from nothing each time.
* Given I create a list, when I choose the type "Packing list", then it is private, opens empty, and has no checkboxes, no "12 of 30" and no
  "Missing" and "Have" filters. <!-- ac: PACK-01.1 M4 -->
* Given a packing list, when I add or edit a line, then it has a name and a number from 1 to 999 (1 if I change nothing); another number is refused with an
  error. <!-- ac: PACK-01.2 M4 -->
* Given a line, when I turn on "per night", or per so many nights (1 to 365), then a trip counts it by its nights. <!-- ac: PACK-01.3 M4 -->
* Given a line, when I turn on "per person", then a trip counts it by its people. <!-- ac: PACK-01.4 M4 -->
* Given a packing list, then I can rename, share, delete and undo as on any list, and the Lists screen shows how many things are on it. <!-- ac: PACK-01.5 M4 -->

**TRIP-01 Start a trip.** As someone who travels, I want one checklist with the right numbers, so that I forget nothing and count nothing (owner, 7985745323:
nights and people; 7986037286: one packing list per trip).
* Given my packing lists, when I choose the type "Trip" for a new list and pick one of them, or tap "Start a trip" on an open one, then type a name, the nights and
  the people and confirm, then a trip opens with every line of that packing list and nothing packed; it is private, also when the packing list is shared. <!-- ac: TRIP-01.1 M4 -->
* Given "T-shirts, 1 per night, per person" and "Tent, 1", when the trip has 5 nights and 4 people, then it says 20 T-shirts and 1 tent. Nights that do not fill a
  period count as a whole one: "Shampoo, 1 per 7 nights" is 1 for 5 nights and 2 for 8. No number is above 9,999. <!-- ac: TRIP-01.2 M4 -->
* Given a packing list with the same thing on two lines, when I start a trip, then both lines are on it, each with its own number. <!-- ac: TRIP-01.3 M4 -->
* Given a started trip, when I change a packing list, then the trip stays as it is, and the other way round. <!-- ac: TRIP-01.4 M4 -->
* Given an empty name, nights outside 1 to 365 or people outside 1 to 50, when I confirm, then the field shows an error and no trip is made. <!-- ac: TRIP-01.5 M4 -->
* Given no network, when I start a trip from a packing list this phone holds whole, then it works and a message says that newer changes by others are not in it; if
  the phone lacks things of it, then a message says it needs a connection and no trip is made. <!-- ac: TRIP-01.6 M4 -->
* Given the app was stopped in the middle of starting a trip, when I open it again, then the unfinished trip is gone and a message says so. <!-- ac: TRIP-01.7 M4 -->
* Given I have no packing list, then "Start a trip" explains what one is and offers to make it. <!-- ac: TRIP-01.8 M4 -->

**TRIP-02 Pack.** As someone packing, I want to tick what is in the bag, so that I see what is missing (owner, 7985793101: one tick when all of a line is packed).
* Given a trip, then its checkbox is called "Packed" (Danish "Pakket"), each line shows its number when it is more than 1, and the top shows the nights, the people and
  "12 of 30 packed". <!-- ac: TRIP-02.1 M4 -->
* Given a shared trip, when someone ticks a line, then everyone sees it packed (SYNC-02). <!-- ac: TRIP-02.2 M4 -->
* Given a trip, when I add, edit or remove a line or change its number (1 to 9,999; another number is refused with an error), then only this trip changes. <!-- ac: TRIP-02.3 M4 -->
* Given I changed a number, when I tap "Undo", then the old number is back; Undo never takes away what the start of the trip put in. <!-- ac: TRIP-02.4 M4 -->
* Given my lists, when I export them, then packing lists and trips are in the file with their numbers. <!-- ac: TRIP-02.5 M4 -->
* Given the Lists screen, then trips and packing lists are among my other lists, each with the icon of its type (owner, 7986242120), and a trip shows how many of its
  lines are packed. <!-- ac: TRIP-02.6 M4 -->
* Given a trip, then its two filters are called "Not packed" and "Packed" and work as "Missing" and "Have" do on other lists (ITEM-05.6). <!-- ac: TRIP-02.7 M4 -->
* Given my trip, then I can share it with my household, as any list. <!-- ac: TRIP-02.8 M4 -->

## 5. Private and shared lists

**VIS-01 Private by default.** As a user, I want new lists to be private, so that I decide what others see (Q3).
* Given I create a list, then only I can see it, even when I am in a household; I need no household to create it (OQ-1). <!-- ac: VIS-01.1 M2 -->
* Given a private list of any other user (in my household or not), then I cannot see it in the app, and the server
  refuses to read or change it (to be covered by rules allow and deny tests, PLAN section 3.1). <!-- ac: VIS-01.2 M2 -->
* Given a list shared with a household I am not in, then I cannot see it, and the server refuses to read or change it. <!-- ac: VIS-01.3 M2 -->

**VIS-02 Share a list with my household.** As a list creator, I want to share one list with my household, so that we can
use it together (for example a shopping list).
* Given I created a private list and I am in a household, when I choose "Share with household" and confirm, then every current
  member sees the list in LIST-01. <!-- ac: VIS-02.1 M2 -->
* Given a list is shared, when a new member joins, then they see it too (OQ-16). <!-- ac: VIS-02.2 M2 -->
* Given I am not in a household, then "Share with household" is disabled, with a message that I need a household to
  share (OQ-20); a household step that leads there comes after v1. <!-- ac: VIS-02.3 M2 -->
* Sharing is per list: sharing one list never shares another.

**VIS-03 Use a shared list.** As a household member, I want to open a list someone shared, so that I see what it
contains and help keep it up to date.
* Given a shared list, when I open it, then I see all its items, years and check states, and who created the list. <!-- ac: VIS-03.1 M2 -->
* Given a list is shared with me, then I can do everything its creator can: add, edit, check and remove items, rename
  the list and delete it (OQ-3); the only exception is stopping the share (VIS-04). <!-- ac: VIS-03.2 M2 -->
* Given a member changes the list, then I see the change (SYNC-02). <!-- ac: VIS-03.3 M2 -->

**VIS-04 Stop sharing.** As a list creator, I want to make a shared list private again, so that I can undo a share.
* Given I created a shared list, when I stop sharing and confirm, then it is private to me again with all its items,
  and the other members no longer see it (OQ-2, OQ-4). <!-- ac: VIS-04.1 M2 -->
* Given a list someone else created is shared with me, then "Stop sharing" is not offered to me, and the server refuses
  the change (to be covered by rules allow and deny tests). <!-- ac: VIS-04.2 M2 -->
* Given a list someone else created is shared with me, when I rename it or change its items, then I cannot change who
  created it or which household it is shared with, and the server refuses such a change (rules allow and deny tests). <!-- ac: VIS-04.3 M2 -->

## 6. Offline and sync

**SYNC-01 Use lists offline.** As a user, I want my lists to work without network (in a shop or a basement), so that a
bad connection never stops me.
* Given I opened my lists before, when there is no network, then I can open them and see their last known items. <!-- ac: SYNC-01.1 M2 -->
* Given there is no network, when I create a list, add, edit, remove or check items, then the change shows at once. <!-- ac: SYNC-01.2 M2 -->
* Given I made changes offline, when the network returns, then the changes are saved and other members get them, with
  nothing for me to do. <!-- ac: SYNC-01.3 M2 -->
* Given there is no network, then a small banner says "Offline: changes are sent when you are online again" (OQ-14). <!-- ac: SYNC-01.4 M2 -->
* Given the phone has no storage left for a change to an item, or for a list that I make, rename or delete, when I make it, then the app stays open, the change is not shown, and a
  message says that it could not be saved. <!-- ac: SYNC-01.5 M2 -->
* Given that, then the message is "Your phone is out of storage. The change was not saved." / "Din telefon har ikke mere
  lagerplads. Ændringen blev ikke gemt." <!-- ac: SYNC-01.6 M2 -->
* Given the same, when I pin or archive a list, share it or stop sharing it, or save my name at the name step, then the app stays open
  too, nothing changes, and I see that message. <!-- ac: SYNC-01.7 M2 -->
* Given I am online and a change of mine has waited to be sent past the limit, then the open list, Lists and Archived
  lists show a small cloud icon in the top bar and no bar, and a tap on it, or TalkBack, gives "Changes are waiting to be
  sent" / "Ændringer venter på at blive sendt" (proposed, M2-412; not owner-approved: M2-O11). <!-- ac: SYNC-01.8 M2 -->
* Given that icon or the offline bar comes or goes, then the rows of the list on the screen do not move; only a list
  scrolled to its very end may shift when the bar goes (proposed, M2-412; not owner-approved: M2-O11). <!-- ac: SYNC-01.9 M2 -->

**SYNC-02 See changes from others.** As a member of a shared list, I want changes from others to appear by themselves,
so that we never work on an old copy.
* Given two members have the same shared list open online, when one checks an item, then the other sees it checked
  without refreshing (PLAN section 7, M2 done-when); time limit for the test: 10 seconds on the CI emulator (M2 plan L16). <!-- ac: SYNC-02.1 M2 -->
* Given two people change the same field of the same item at about the same time, then the last write wins (PLAN
  section 1, Sync); changes to different fields are both kept (PLAN section 3.2). <!-- ac: SYNC-02.2 M2 -->
* Given I edited an item offline and another member deleted it meanwhile, when the network returns, then the item stays
  deleted and I see a short message that it was removed (PLAN section 3.2). <!-- ac: SYNC-02.3 M2 -->
* Given more than three items I changed in one list were removed by others, and the messages name them (outside that
  list), then the first three names each get a message (items of one name share it), and one more message counts the
  items after them, for example "12 more items were removed from Groceries". The count is per list (owner decision
  8087343121). Once it has been shown (or the last name, when nothing is counted), a later removal is named again. <!-- ac: SYNC-02.8 M2 -->
* Given a list I have open is deleted, stops being shared, or leaves the household with its creator (HH-05, HH-06),
  then I leave it and see a short message. <!-- ac: SYNC-02.4 M2 -->
* Given I edited a list offline and lost access to it meanwhile (the cases above, or I was removed), when the network
  returns, then my unsent edits to that list are dropped and I see the same short message. <!-- ac: SYNC-02.5 M2 -->
* Given my phone queued changes offline and the server's rules changed meanwhile so that they refuse them, when the
  network returns, then each refused change is tried once more and then dropped, the list shows what the server holds,
  and I see one short message: "1 change could not be saved" ("2 changes could not be saved" for several); the app
  then checks its required version again, so an app too old for the new rules shows "Update the app" (V4 of
  docs/TESTING.md section 10). <!-- ac: SYNC-02.6 M2 -->
* Given my phone queued changes to items, a new list or a new list name and the app was closed before the server
  answered, when the app is started again and the server has refused any of them, then, once there is a network, I see one
  general message, "Some changes could not be saved", not one that names each change (owner, 7929668571 item 3). It also
  covers a change refused because I lost access to the list meanwhile (owner, 8038508439 item 2). A list
  I deleted is not checked.
  <!-- ac: SYNC-02.7 M2 -->
* Given I added items without a network and the list became full meanwhile, when the network returns, then the message says how many of mine were
  not added, on the open list or, with the list's name, on the Lists screen: "The list is full: 6 items were not added" / "Listen er
  fuld: 6 ting blev ikke tilføjet". <!-- ac: SYNC-02.9 M2 -->

**SYNC-03 Actions that need the network.** As a user, I want a clear message when something needs a connection, so that
I don't wait for nothing.
* Given there is no network, when I sign in the first time, create an account, verify my email, reset or change my
  password, open an invite link, join, create, leave or manage a household, create an invite, share a list, stop
  sharing it or delete a shared list (LIST-04.3), delete my account, or turn two-step verification on or off, then I see "This needs a connection" and
  nothing half-done is left behind (OQ-22). Deleting the account and turning two-step verification on or off need a
  recent sign-in with the server (AUTH-04, AUTH-09), so they cannot wait offline. <!-- ac: SYNC-03.1 M1 -->

**SYNC-04 See the other side of a conflict** *(M3, owner-approved 2026-12-24, 8029096135)*. As a member of a shared list, I want "Undo" to show
what the other person wrote when we both changed the same thing, so that neither version is lost (owner, #15 comment 6991020343).
* Given two people changed the same name or year without seeing each other's change, when the one whose version won taps "Undo", then
  the other person's version is shown at once, and a message with "Redo" says so and stays until I act, dismiss it or leave the list
  (as in OQ-39; owner, 8029096135). <!-- ac: SYNC-04.1 M3 -->
* Given that, when I tap "Redo", then the version that won is back. <!-- ac: SYNC-04.2 M3 -->
* Given that, when I tap "Undo" once more instead, then the value from before both changes is shown. <!-- ac: SYNC-04.3 M3 -->
* Given I removed an item that someone else had edited without my seeing it, when I tap "Undo", then the item is back with their
  edit. <!-- ac: SYNC-04.4 M3 -->
* Given I tap "Undo" on two of my phones at the same time, then one change is taken back, not two. <!-- ac: SYNC-04.5 M3 -->
* Given I tapped "Undo" before my phone had seen what someone else wrote in the same name or year, when I tap "Undo" again, then their
  value is shown. <!-- ac: SYNC-04.6 M3 -->

## 7. Language

**LANG-01 English or Danish.** As a user, I want the app in my language, so that it is easy to use.
* Given my phone is set to Danish, then every screen, message and plural is in Danish; for any other language it is in
  English. <!-- ac: LANG-01.1 M1 -->
* Given Danish text is longer, then no screen cuts it off. <!-- ac: LANG-01.2 M1 -->
* Given list and item names, then they are shown as typed and never translated. <!-- ac: LANG-01.3 M2 -->

**LANG-02 Switch language.** As a user, I want to pick English or Danish for this app only, so that it does not have to
follow my phone.
* Given I pick the other language in Android's per-app language setting (no switch inside the app in v1, OQ-12), when I
  return to the app, then every screen uses it without a reinstall and my lists
  are unchanged. <!-- ac: LANG-02.1 M1 -->

## 8. Not in v1

Decided as not in v1 (Q1, Q2, Q4); the ones marked *later* are planned for a later milestone:
* A pre-filled catalogue of every release to tick off (*later*, Q1); its data source and licensing are open.
* Per-item status (own / wishlist), quantity and photo (*later*, Q2): not built and not shown. Only packing lists and trips have a number per line (M4, section 4.1).
* Special shopping-list features: aisles or categories, units, merging duplicates, history of bought items (*later*, Q4).
* Recipes, and weekly meal planning (*later*, Q4).
* Sharing a list with one person, with guests, or with people outside the household (Q3 shares with the household).
* More than one household per user (PLAN section 3: a user record holds one household id).
* Sign-in with an email link ("magic link", OQ-27); reconsidered only if the project moves to the paid Blaze plan.
* Choosing an app theme (THEME-01, parked until after v1); v1 has one palette, Petrol (T1).
* Notes and tags on items: in no milestone of [the plan](../PLAN.md). Barcode scanning and title lookup: M5 (its sections 1 and 7). None is in
  the v1 item of Q2 (OQ-15). Packing lists and trips come in M4 (section 4.1). Search is
  not in v1; sorting, My order (ITEM-08) and the "Missing" and "Have" filters are (OQ-8).

**THEME-01 Choose an app theme** (parked until after v1, like the barcode items of OQ-36; not built, not tested
and not shown in v1). As a user, I want to pick the app's colour theme, so that the app looks the way I like.
* Given the app has more than one theme, when I open the theme setting and pick one, then every screen uses it at once,
  in light and in dark, and it is still in use after I restart the app.
* Given I have never picked a theme, then the app uses Petrol, the v1 palette (T1).
* Given any theme, then every text and control pair keeps the WCAG AA contrast (4.5 for text, 3 for the outline), in light
  and in dark; a theme that fails the check in `design/tokens.json` is not offered.
* Given the setting, then its name, the theme names and any message are in English and Danish (LANG-01).
* Which themes are offered, whether the choice follows me to another phone, and whether "follow the phone's colours" is one of them
  are open and decided when this story is planned.
**Constraint for v1:** design tokens stay theme-swappable. Colors are Material roles only (`design/tokens.json`), `Theme.kt`
builds the `ColorScheme` from one color set per theme, and no screen or page hard-codes a palette value, so a theme is a
new light and dark set with nothing else to change. Enforced today by `scripts/design_tokens.py` (both themes have the same
roles, every required contrast pair passes) and by the tests against the retired teal values; that `Theme.kt` is built from
the tokens, and that no screen hard-codes a color, is checked with M1-04 and the M1 screens, not yet.

## 9. Leave room for

These are constraints for the data model and screens; v1 builds none of them (M2 planning decides how):
* **Item status, quantity and photo** (Q2): the v1 item is a name and "I have it", plus in a collection list an
  optional release year and re-release year (OQ-6); it gets more fields later without breaking items saved by v1, and the v1 "I have it" check can
  become "own" in a later status without losing data.
* **Per-list permissions** (OQ-3): later the creator may choose per list who can edit and who can only view; v1 gives
  everyone the list is shared with the creator's rights (except stopping the share).
* **Keeping shared lists on leaving** (OQ-5): later a person who leaves chooses, per shared list they created, whether
  it stays with the household; in v1 it always goes with them.
* **Who added an item** (OQ-18): each item records who added it, so OQ-18 (decided) can show added-by, or "former member".
* **Catalogue** (Q1): a list can later be filled from a catalogue, and an item can point at a catalogue entry while
  keeping the user's own check state and edits.
* **List types** (Q4): a list carries a type (PLAN section 3 has a `kind` field; v1 has plain and collection), so a shopping list or a recipe-linked
  list can get its own features later without moving data; turning a plain list into a collection list may come later
  (OQ-32).
* **Recipes and meal planning** (Q4): other features must be able to add items to a shared list (a recipe's ingredients
  to the shopping list; a week's meal plan to the shopping list).
* **Infinite undo/redo per list** (owner, 2026-11-18, #15 comment 6991020343): "After v1, we need to have infinite global
  undo/redo internally for each list. This should include conflict handling, so an undo after a conflict shows the other
  side of the conflict." v1 builds none of it: it keeps no history and stays last write wins per field (SYNC-02, PLAN
  section 3.2). The constraint is only that the v1 design must not rule out adding, later, a per-list history of changes
  across all members that undo and redo can replay in order, and keeping the side that lost a conflict so an undo can
  show it. Approved for M3 (2026-12-24, 8029096135): ITEM-06, ITEM-07 and SYNC-04.
* **Photos**: storing images likely needs Cloud Storage, which may require the paid Firebase plan (PLAN section 1 says
  free Spark); to check when photos are planned.

## 10. Decided questions

Answered by the owner on 2026-11-15 to 2026-11-19 (state issue #15); the stories above follow them.

**Labels for the M1 strings** (decided): the re-release year is "re-release year" in English and "Genudgivelsesår" in Danish
(OQ-19); an item is "ting" in Danish; the checkbox is "I have it", Danish "Jeg har den" (OQ-7).

| Id | Decision (owner, 2026-11-15 unless marked) | Stories |
|---|---|---|
| OQ-1 | **Decided:** no household is needed to create lists. After sign-in a user can create private lists at once; creating or joining a household is needed only to share a list. Whether the household is created behind the scenes is left to M1/M2 planning. | HH-01, LIST-02, VIS-01, VIS-02 |
| OQ-2 | **Decided:** only the creator of a list can stop sharing it; everything else is equal for everyone the list is shared with (OQ-3). | LIST-03, LIST-04, VIS-04 |
| OQ-3 | **Decided:** in v1 everyone a list is shared with has the same rights as its creator: add, edit, check and remove items, rename the list, delete the list. Per-list permissions come later (section 9). | VIS-03, LIST-03, LIST-04, ITEM-01..04 |
| OQ-4 | **Decided:** stopping sharing is in v1; the list becomes private to its creator again and the other members lose access. | VIS-04 |
| OQ-5 | **Decided:** in v1 every list a person created goes with them when they leave the household, are removed, or delete their account, including the shared lists they created (the other members lose those lists); items they added to other people's lists stay (OQ-18). Later the leaver chooses per shared list whether it stays (section 9). | AUTH-04, HH-05, HH-06 |
| OQ-6 | **Decided:** the year is optional, valid from 1900 to the current year plus 50. An item can have two years: the original release year and, optionally, a re-release year (rules between them: OQ-19). | ITEM-01, ITEM-02, ITEM-05 |
| OQ-7 | **Decided (2026-11-16):** the checkbox is always "I have it" ("Jeg har den") in v1; it may depend on the list type later. M4: on a trip it is "Packed" ("Pakket"); a packing list has none. | ITEM-04, TRIP-02 |
| OQ-8 | **Decided (2026-11-16):** items sorted per list type (ITEM-05); lists by most recently used by default, or by name when the user chooses (amended, issue #966: a sort menu on the Lists screen, the choice kept on the device); the Lists screen can show all types of list or one, also kept on the device (amended, owner decision 7986563170); "Missing" and "Have" filters in v1, one at a time, remembered per list on the phone only and deleted with the account's other data there (amended, owner decisions 7960339699 and 7960457991); no search; every list can also be shown in My order, which its members arrange by hand and share (amended, owner decisions 8038637539 and 8046638875). Checked items stay in place. Pinned lists come first (amended, owner decision 7986242120). Archived lists are behind the "Archived" row (amended, owner decision 7986391877). | LIST-01, LIST-05, LIST-06, LIST-07, ITEM-05, ITEM-08 |
| OQ-9 | **Decided (2026-11-16):** progress ("12 of 30") as small text under the list name and at the top of the list. | LIST-01, ITEM-05 |
| OQ-10 | **Decided (2026-11-16):** deleting an item has no confirmation and an undo (timing: OQ-39); deleting a list asks to confirm first. | LIST-04, ITEM-03 |
| OQ-11 | **Decided (2026-11-18, issue #15 comment 6991876940):** two items in one list may have the same name; the app shows a quiet hint ("Already in this list") while typing but does not block; in collection lists the years tell them apart. | ITEM-01 |
| OQ-12 | **Decided (2026-11-16):** only Android's per-app language setting in v1, no switch inside the app. | LANG-02 |
| OQ-13 | **Decided (2026-11-17, see M1-14 in [M1](../milestones/M1.md)):** signing out removes the local copy of the user's data from the phone. | AUTH-03 |
| OQ-14 | **Decided (2026-11-16):** a small banner shows the offline state and that changes wait to be sent. **Proposed change (M2-412, issue #1942; not owner-approved: M2-O11):** online, a small icon in the top bar in place of the banner; the offline banner stays, where it moves no row. | SYNC-01 |
| OQ-16 | **Confirmed (2026-11-18, issue #15 comment 6991888410):** a member who joins later sees all lists already shared with the household (sharing is per household, not per person). | VIS-02 |
| OQ-17 | **Decided (2026-11-16):** when a household is deleted, its shared lists go back to being private to their creators; nothing is lost, creators are notified and may share again later. This is the one exception to the OQ-5 rule: a member who leaves, is removed or deletes their account still takes the lists they created with them. | AUTH-04, HH-05, HH-06 |
| OQ-18 | **Decided (2026-11-18, issue #15 comment 6992089109):** an item belongs to the list it is in. (a) Items a person added to other people's lists stay there (shown as added by a former member); (b) items others added to that person's shared lists go with those lists. On account deletion the person's name on remaining items is removed (anonymised). **Added (2026-11-19, #15 comment 7000527780):** when another member removes an item and taps Undo, the item keeps its original adder, not the member who pressed Undo. **Decided (M2 planning, #640 comment 7459231100):** Q1 A, lazy anonymise of former members' uids when a member opens the list, and the soft delete nulls households.createdBy; Q2 A, v1 shows no adder. | AUTH-04, HH-05, HH-06 |
| OQ-19 | **Decided (2026-11-16):** no rule between the two years: each is optional, either may be set alone and in any order; each only has to be from 1900 to the current year plus 50. Labels: English "re-release year", Danish "Genudgivelsesår". | ITEM-01, ITEM-02, ITEM-05 |
| OQ-20..22 | **Decided (2026-11-16):** see [flow section 10](flow.md#10-new-open-questions): sharing without a household is disabled; an invite page "install, then tap the link again"; household, invite and sharing actions need a connection. **Amended (owner decision 8087044782 on #1589):** so does deleting a shared list; a private list can still be deleted offline (LIST-04). | VIS-02, HH-03, SYNC-03, LIST-04 |
| OQ-23 | **Decided (2026-11-16):** email and password sign-in is built together with Google in v1 (M1), not later. Google stays the main button. **Amended (2026-11-23, owner decision, #15 comment 7110878938):** Google sign-in does not block v1. v1 ships with email and password only; Google stays in the code behind a build-time switch in :app (M1-86), off in v1, and is turned on after v1 once Tally has a public support email (M3-O1, then M3-O2 and M3-O3, then an app update). While the switch is off, "Continue with Google" is not shown. **Amended (owner decision 7272832415 item 3 on #431, M1-154):** the public support email exists, so Google sign-in is on in v1 and the 2026-11-23 "after v1" part no longer holds; the off state stays a build-time parameter (`-Ptally.googleSignIn=false`, M1-86, M1-139). | AUTH-01, AUTH-05..08, AUTH-10 |
| OQ-24 | **Decided (2026-11-16):** two-step verification with an authenticator app (TOTP) is optional, for password accounts. | AUTH-09 |
| OQ-25 | **Decided (2026-11-16):** accept the Identity Platform upgrade for TOTP if it needs no billing; the owner verifies this first, so AUTH-09 depends on it. | AUTH-09 |
| OQ-26 | **Decided (2026-11-16):** passwords have at least 12 characters and no other rules; the Firebase password policy in Require mode plus a check in the app. | AUTH-05, AUTH-08 |
| OQ-27 | **Decided (2026-11-16):** no email-link ("magic link") sign-in in v1; reconsider only on the Blaze plan. | section 8 |
| OQ-28 | **Decided (2026-11-16):** a lost authenticator app is reset by hand in the Firebase console; no backup codes in v1; the warning never mentions an administrator. | AUTH-09 |
| OQ-29 | **Decided (2026-11-16):** Firebase's default pages and email templates, translated to English and Danish in the console (template languages to check in M1); own pages may come later. | AUTH-06, AUTH-08 |
| OQ-30 | **Decided (2026-11-16):** a planner drafts the privacy text in Danish and English during M1, naming Google as processor; the owner approves it; ready before anyone but the owner installs the app. | AUTH-05 |
| OQ-31 | **Decided (2026-11-16):** changing the password is in v1 (AUTH-11); changing the email and linking a second method come after v1. | AUTH-10, AUTH-11 |
| OQ-32 | **Decided (2026-11-16):** a list's type cannot be changed in v1. Turning a plain list into a collection list may come later (section 9). | LIST-02 |
| OQ-33 | **Decided (2026-11-16):** collection lists put items without a release year last; plain lists sort by name ignoring case, with æ, ø, å after z. **Amended (owner decision 8087324179 on #1589):** numbers in names sort as numbers, so "Bind 2" comes before "Bind 10", wherever names are sorted by this rule: the open list, a collection within one release year, the Lists screen and the export. | ITEM-05, LIST-01 |
| OQ-34(b) | **Decided (2026-11-17, M1.md):** a password reset may add a password to a Google-only account (same account, no lists lost); M1-130 records what Firebase does. | AUTH-08, AUTH-10 |
| OQ-34(c) | **Decided (2026-11-17, texts 2026-11-19, issue #192):** every failed password sign-in shows "Wrong email or password. If you signed up with Google, use Continue with Google." / "Forkert e-mail eller adgangskode. Hvis du oprettede dig med Google, så brug Fortsæt med Google." The Google button is "Continue with Google" / "Fortsæt med Google". **Note (2026-11-23, #15 comment 7110878938):** while the Google switch is off, the "If you signed up with Google, use Continue with Google." sentence is hidden and only "Wrong email or password." / "Forkert e-mail eller adgangskode." is shown. **Amended (owner decision 7272832415 item 3 on #431, M1-154):** the switch is on in v1, so the sentence now shows by default; it is hidden only in a build with `-Ptally.googleSignIn=false`. | AUTH-01, AUTH-07 |
| OQ-34(a), non-Gmail | **Decided (2026-11-17, texts 2026-11-19):** Google is trusted only for `@gmail.com`. A non-Gmail Google account whose email has a password account fails with "This email already has an account. Sign in with your email and password." / "Der findes allerede en konto med denne e-mail. Log ind med din e-mail og adgangskode." | AUTH-10 |
| Name | **Decided (2026-11-19, issue #191):** a required "Your name" at create account, and on the first Google sign-in (filled in from Google); editable in Account; members never see emails. | AUTH-05, AUTH-12, HH-04 |
| OQ-34(d) | **Decided (2026-11-18, issue #15 comment 6991970000):** accept for v1 that Firebase sign-up reveals an existing email to direct API callers; the app shows the same screen either way (AUTH-10); App Check (M1-26) makes scripted calls harder. Parts (a) to (c) are in M1. | AUTH-10 |
| OQ-35 | **Decided (2026-11-18, issue #15 comment 6991995012):** "most recently used" (LIST-01) = last opened by me, kept on the device only (no Firestore writes or reads); lists never opened on this device follow `updatedAt`. Pinned lists come first (owner decision 7986242120); "last opened" stays on the device. | LIST-01, LIST-05 |
| OQ-38 | **Decided (2026-11-18, issue #15 comment 6992014550):** no Blaze backups; an in-app export of every list I can see (my own lists and lists shared with me; scope decided 2026-11-19, #15 comment 7000534815) to a JSON or CSV file through the system file picker, in M2, before the first external tester (also covers data portability). | none yet (M2) |
| OQ-39 | **Decided (2026-11-18, issue #15 comment 6992067725):** follow Material 3: the Undo snackbar stays until the user acts, dismisses it or leaves the list (the delete is already written); the 10 s in the wireframes is dropped. Replaces the 10 seconds in OQ-10. | ITEM-03 |
| T1 | **Decided (2026-11-17, issue #15 comment 6956773225):** the app palette is Petrol (a teal leaning blue, with an amber offline bar), light and dark, in `design/tokens.json`. After v1 users may pick a theme themselves (THEME-01); tokens stay theme-swappable. | THEME-01 |
| Types | **Decided (2026-11-16, issue #15 comment 6927705004):** two list types, chosen at creation: plain (default; name and "I have it", sorted by name) and collection (also the two optional years under OQ-6 and OQ-19; sorted by release year, then name). | LIST-02, ITEM-01, ITEM-02, ITEM-05 |

## 11. Open questions

For the owner to decide (the collaborator may advise). Nothing above depends on a guess about these. **Blocks** says
which next step needs the answer first; *later* means it blocks no design step. No open question blocks the app-flow
diagram (M0.5-02) any more.

| Id | Question | Stories | Blocks |
|---|---|---|---|
| OQ-15 | **Decided 2026-11-18 (issue #15 comment 6991933333), PLAN update in progress** (packing, trips and barcodes come after v1, M3 or later; a planner agent updates `docs/PLAN.md`). Earlier question: the plan (sections 1, 3, 3.1 and 7) still describes inventory items with notes, tags and barcodes, packing lists, trips, and lists that every member can read. Who updates the plan to match Q1-Q4 and private lists, and in which milestone do the packing and barcode features now belong? | all | waiting for the PLAN update PR |
| OQ-34 | Still open from the M1 test-project check: (a) for a `@gmail.com` address that already has a password account, does Firebase link Google to it, replace the password sign-in, or refuse? (b), (c), the non-Gmail case of (a) and (d) are decided: see section 10. In every case the app must not lose lists or create a second account, and its screens must not reveal whether an account exists (AUTH-10). | AUTH-01, AUTH-10 | M1 planning |

**Plan gaps for the next planner** (not decisions): the user's name (AUTH-12) is asked before a household exists, but
PLAN section 3 stores `displayName` only on the member document; the planner must say where the name lives without a
household, that the create and join batches copy it to the member document, and that an edit (wireframe 43) updates
both. Lists can exist without a household (OQ-1) and move with their
creator (OQ-5), but PLAN section 3 stores every list under a household. Lists need a creator and a sharing state, and new
security rules: the creator can do everything; members of the household a list is shared with can do everything except
stop the share or change the list's creator or household (OQ-2, OQ-3, OQ-4); today members can read everything under the household (PLAN section 3.1). These need
allow and deny tests and the `risk:high` tag, and change the M1 and M2 scope in PLAN section 7. PLAN section 3.1 deletes
everything under a deleted household, but shared lists must go back to their creators (OQ-17). There are no Cloud
Functions, so the planner must say who returns them: the security rules and each creator's own client (the creator makes
their own lists private again, the same way as VIS-04), not the household owner's client. The PLAN section 3 item
has no year fields; the v1 item needs a name, the check, and in a collection list two optional years (1900 to the
current year plus 50); the list's `kind` holds its type.
Sign-in (OQ-23 to OQ-27) adds to M1: the rules need an `email_verified` check (also for reading an invite) with allow
and deny tests, and the password, verification, reset and same-email flows are `risk:high`, in PRs split by concern.
