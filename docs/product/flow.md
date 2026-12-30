# Tally app flow (v1)

Status: owner-approved 2026-11-18 (issue #15 comment 6991804241); T2 text size decided (owner, 2026-11-18, issue #15 comment 6991847257) and screen 32a closed (comment 6992107414); recorded in docs/milestones/M1.md section 6.

Task M0.5-02. Status: **owner-approved 2026-11-18** (M0.5-O1, issue #15 comment 6991804241).
Source: the [v1 user stories](stories.md) and the owner decisions they record (Q1-Q5, OQ-1 to OQ-6, OQ-17, OQ-19,
OQ-23 to OQ-33, the two list types; state issue #15). This document adds no product decision: every step names the story it comes from, and anything still
open is marked **OQ-n** as in [stories section 11](stories.md#11-open-questions). New questions this flow raised are in
[section 10](#10-new-open-questions).
Parts marked **M3** (undo and redo, section 5.1; an account deletion that takes days) come after v1; **owner-approved 2026-12-24** (M3-O4, comment 8029096135 on #1430), and the words for changes that one tap skips 2026-12-26 (M3-O13, comment 8103884923 on #1704).
The log of changes, also M3 (section 5.2), is a draft until M3-O9.
Parts marked **M4** (packing lists and trips, sections 4.1 and 5.4) are **owner-approved 2026-12-26** (M4-O2, comments 8073670572 and 8104247596 on issue 1704).
The six texts of [section 8.1](#81-texts-of-code-review-4) are **owner-approved 2026-12-26** (M2-O6, comment 8103976316 on issue 1704).
The texts and privacy words of [section 8.2](#82-texts-of-code-review-5) are **owner-approved 2026-12-27** (M2-O8, comments 8114871132 and 8114890318 on issue 1704).

## How to read this

* Each box or arrow names the story ids it comes from (`AUTH`, `HH`, `LIST`, `ITEM`, `VIS`, `SYNC`, `LANG`, `PACK`, `TRIP`), so
  wireframes (M0.5-03) and later acceptance tests can trace back to [stories.md](stories.md).
* Words are the ones of [stories "How to read this"](stories.md#how-to-read-this): *user*, *household*,
  *household owner*, *list creator*, *private list*, *shared list*, *item*, "I have it".
* Screen names are working names for M0.5-03: **Sign-in** (Google first, then "Use email and password", AUTH-01),
  **Email sign-in** (sign in, create account, reset password: AUTH-05, AUTH-07, AUTH-08), **Verify email** (AUTH-06),
  **Lists** (all lists I can see and have not archived, LIST-01), **Archived** (the lists I put away, LIST-06), **Open list**
  (one list and its items, ITEM-05), **Changes** (the log of changes of one list, LIST-08, M3), **Start a trip** (TRIP-01, M4), **Household** (HH-04), **Join** (HH-03), **Account** (sign out, delete account,
  two-step verification, change password; no language switch, OQ-12).
* A dotted arrow is something that happens later, not a tap. A step marked OQ-n is not decided: the diagram shows
  where the answer plugs in, not the answer. A step marked **proposed** is the planner's recommended answer to an open
  question, drawn so the flow is complete; it changes if the owner decides otherwise.
* Every confirmation can be cancelled, and then nothing changes.
* "Needs a connection" means the step stops with a message when there is no network and leaves nothing half done
  (SYNC-03).

## 1. Screen map

```mermaid
flowchart TD
    start(["App opens"]) --> gate{"Version below the minimum?<br>START-01"}
    gate -- "yes" --> upd["Update the app, full screen, no way past it<br>START-01, wireframe 41"]
    gate -- "no, or cannot be read" --> signed{"Signed in?<br>AUTH-02"}
    signed -- "no" --> signin["Sign-in<br>AUTH-01"]
    signed -- "yes, also offline" --> ver{"Email verified?<br>AUTH-06"}
    ver -- "no, at every start until verified" --> verify
    ver -- "yes (Google accounts always)" --> named{"Name saved?<br>AUTH-12"}
    named -- "no" --> nm0["Your name, required; system Back leaves the app, nothing saved<br>AUTH-12, wireframe 42"] --> heal
    named -- "yes" --> heal{"Removed from the household, or household deleted?<br>HH-06, M1-18"}
    heal -- "no answer needed: the home shows while this is checked" --> lists["Lists<br>LIST-01<br>most recently used first, progress: OQ-8, OQ-9, OQ-35"]
    heal -- "yes" --> notice["Notice dialog once over the home, then continue<br>HH-06"] --> lists
    signin -- "Google account picked" --> named
    signin -- "Use email and password" --> email["Email sign-in<br>AUTH-05, AUTH-07, AUTH-08, AUTH-10"]
    email -- "signed in, email verified" --> named
    email -- "email not verified" --> verify["Verify email<br>AUTH-06"]
    verify -- "verified" --> named
    verify -- "Sign out" --> signin
    link(["Invite link opened<br>HH-03"]) --> signed2{"Signed in?"}
    signed2 -- "no" --> signin2["Sign-in or create account and verify, then Join<br>AUTH-01, AUTH-05, AUTH-06, HH-03"]
    signed2 -- "yes" --> join["Join<br>HH-03"]
    signin2 --> join
    join --> lists
    lists -- "tap a list" --> open["Open list<br>ITEM-05, VIS-03"]
    lists -- "Create list" --> open
    lists -- "Create list, type Trip" --> strip["Start a trip<br>TRIP-01, M4"]
    open -- "Start a trip, on a packing list" --> strip
    strip -- "Start trip" --> open
    lists -- "Archived row, only with archived lists of the type shown" --> archived["Archived<br>LIST-06"]
    archived -- "tap a list" --> open
    open -- "back, when opened from Archived" --> archived
    archived -- "back, or no archived list of the type shown left" --> lists
    lists --> household["Household<br>HH-01..06"]
    lists --> account["Account<br>AUTH-03, AUTH-04, AUTH-09, AUTH-11"]
    open -- "back" --> lists
    account -- "sign out or account deleted" --> signin
```

The start-up gates run in this order, and every step is skipped once it is passed (M1.md section 5, P10): update gate
(START-01), signed in (AUTH-02), email verified (AUTH-06), name saved (AUTH-12), then the home. The dialog that goes on
with an unfinished account deletion (AUTH-04) comes after the update gate and before the others (START-01.6). The household notices
(the removed member and household deleted dialogs, HH-06) do not hold the start back: they are checked behind the home
and show over it, at once when one is already known. A signed-in user whose email is not verified sees the
Verify email screen (27) at every start until verified; its "Sign out" leaves (owner decision on #15, comment
7058176190, Q2 A). In M1 the home is the Lists screen in its empty state (wireframe 02) without "Create list", with the
same top bar (household icon, avatar to Account; Q1 A); there is no separate wireframe, and M2 fills the same screen.
Sign out is on the Account screen (wireframe 18; Q4 A), which holds the crash-report switch (M1-25); there is no separate Settings screen.

## 2. Sign-in, first use and account

Google is the main button: there is no separate sign-up, the first Google sign-in creates the account (AUTH-01). The
second button, "Use email and password", leads to [section 2.1](#21-email-and-password). A new user can make private
lists at once and needs no household (OQ-1, VIS-01).

```mermaid
flowchart TD
    open(["First start on this phone"]) --> si["Sign-in screen only<br>AUTH-01"]
    si -- "Continue with Google" --> net{"Network?"}
    net -- "no" --> nonet["Message: first sign-in needs a connection<br>AUTH-01, SYNC-03"] --> si
    net -- "yes" --> picker["System account picker<br>AUTH-01"]
    picker -- "cancel" --> si
    picker -- "account picked" --> known{"Account already<br>has lists?"}
    known -- "no, new account" --> nm["Your name, filled in from Google, required<br>AUTH-12, wireframe 42"] --> home["Lists, empty state with Create list<br>LIST-01"]
    known -- "yes, for example a new phone" --> mine["Lists with my lists<br>AUTH-01, LIST-01"]
    home -. "later starts, also offline" .-> home2["Lists without signing in again<br>AUTH-02"]
    home2 -. "the session ended, not on this phone" .-> ended["Line: signed out, and unsent changes are lost if there were any<br>AUTH-02.2, AUTH-02.3, section 8.1"] --> si
    acc["Account"] -- "Sign out" --> unsent{"Wait for pending<br>changes finished?"}
    unsent -- "yes" --> wipe["Local copy removed (OQ-13)<br>AUTH-03"] --> si
    unsent -- "no, offline or timeout" --> unc["Always confirm: changes not yet sent will be lost<br>(wording A if an unsent change is known, B if not)<br>AUTH-03, M1-14, wireframes 39, 45"]
    unc -- "cancel" --> acc
    unc -- "Sign out anyway" --> wipe
    acc -- "Your name" --> ename["Edit name<br>AUTH-12, wireframe 43"] --> acc
    acc -- "Change password" --> chpw["Sign in again, new password of at least 12<br>AUTH-11, OQ-31"]
    acc -- "Turn on two-step" --> warn["Warning: losing the app may lose access to the account;<br>open the app or copy the key, or scan a QR code; then a code<br>AUTH-09, OQ-28"]
    acc -- "Delete account" --> owner{"Household owner<br>with other members?"}
    owner -- "yes" --> transfer["Guide: transfer ownership first, nothing deleted<br>AUTH-04, HH-06, wireframe 38"]
    owner -- "no" --> confirm["Confirm: my lists, private and shared, are deleted<br>AUTH-04, OQ-5"]
    confirm -- "cancel" --> acc
    confirm -- "confirm" --> reauth{"Server wants a<br>recent sign-in?"}
    reauth -- "yes" --> again["Sign in again with the same method,<br>code if two-step is on, then continue<br>AUTH-04, AUTH-09"] --> long
    reauth -- "no" --> long{"History too long to delete in one day?<br>AUTH-04.5, M3"}
    long -- "yes" --> days["My lists are gone for everyone; Close Tally is the only way on<br>AUTH-04.5, wireframe 52, M3"]
    days -. "each later start goes on by itself" .-> rest{"Lists and history all deleted?<br>AUTH-04.5, M3"}
    rest -- "no" --> days
    rest -- "yes, and the last sign-in is too old by now" --> reauth
    long -- "no" --> gone["Account and my lists deleted; if I was the last member,<br>the household too (OQ-17)<br>AUTH-04"] --> si
```

### 2.1 Email and password

Every Firestore read and write except my own account record needs a verified email (`email_verified`); no rule relies on a two-step claim (stories
section 1). Password: at least 12 characters, no other rules (OQ-26). Each step needs a connection (SYNC-03).
A form keeps what was typed, with its button off, until the next screen shows (AUTH-07.5), and the email goes along to and from "Forgot password" (AUTH-08.5).

```mermaid
flowchart TD
    si["Sign-in screen<br>AUTH-01"] -- "Use email and password" --> es["Email sign-in<br>AUTH-07"]
    es -- "Create account" --> ca["Your name, email and password<br>AUTH-05, AUTH-12"]
    ca -- "empty name, invalid email or password under 12" --> caerr["Field error, nothing created<br>AUTH-05, AUTH-12, OQ-26"] --> ca
    ca -- "valid: a new account, or the email has one with another password" --> ve["Verify email: Continue, Send again, Sign out;<br>same screen and same line about an existing account for everyone;<br>says so if the email could not be sent (section 8.1)<br>AUTH-06, AUTH-10, wireframe 27"]
    ca -- "valid, and the password of the account that the email has: signed in to it<br>AUTH-05.8" --> ok
    ve -- "Continue, link not opened yet" --> vnot["Message: not verified yet<br>AUTH-06"] --> ve
    ve -- "Continue, link opened" --> home["Lists, or Join if I came from an invite<br>AUTH-06, HH-03"]
    es -- "email and password" --> ok{"Right?"}
    ok -- "no" --> wrong["Wrong email or password, with the hint to use Continue with Google;<br>after many tries: try again later<br>AUTH-07, OQ-34(c), wireframe 24"] --> es
    ok -- "yes, email not verified" --> ve
    ok -- "yes, two-step on" --> code["Enter 6-digit code<br>AUTH-09, OQ-25"]
    code -- "right code" --> home
    code -- "wrong code" --> codeerr["Wrong code: error;<br>after many tries: try again later<br>AUTH-09"] --> code
    ok -- "yes" --> home
    es -- "Forgot password" --> rp["Always: if an account exists,<br>we sent an email;<br>Google-only email: OQ-34(b)<br>AUTH-08"]
    rp -. "link opened" .-> newpw["New password, at least 12;<br>expired or used link: message<br>AUTH-08"] --> es
    si -- "Google, the email has a password account" --> gsame{"Gmail address?"}
    gsame -- "no" --> coll["Message: this email already has an account, sign in with email and password;<br>no second account<br>AUTH-10, wireframe 44"] --> si
    gsame -- "yes" --> gmail["Firebase handling, checked in M1 (OQ-34(a)); no lists lost<br>AUTH-10"]
```

## 3. Household

A household is needed only to share a list (OQ-1). One household per user (HH-01).

```mermaid
flowchart TD
    hh["Household screen"] --> inhh{"In a household?"}
    inhh -- "no" --> offer["Create household or wait for an invite link<br>HH-01, HH-03"]
    offer -- "name, confirm" --> valid{"Name empty<br>or only spaces?"}
    valid -- "yes" --> nameerr["Field error, nothing created<br>HH-01"] --> offer
    valid -- "no" --> created["Household exists; I am household owner and only member<br>HH-01"]
    inhh -- "yes" --> members["Members with display names, household owner marked<br>HH-04"]
    created --> members
    members -- "Invite" --> inv{"Network?"}
    inv -- "no" --> invnet["Message: needs a connection<br>SYNC-03"]
    inv -- "yes" --> share["Single-use link, valid 7 days; Android share sheet<br>HH-02"]
    members -- "Revoke invite (its creator or household owner)" --> revoked["Link no longer works<br>HH-02"]
    members -- "Leave (not household owner)" --> leave["Confirm: lists I created go with me, private;<br>members lose those I shared<br>HH-05, OQ-5, wireframe 34"]
    leave -- "cancel" --> members
    leave -- "confirm" --> left["Not in a household; I no longer see others' shared lists;<br>my invites deleted<br>HH-05"]
    members -- "Remove member (household owner)" --> removed["Member loses others' shared lists, their open invites stop working;<br>their lists go with them<br>Confirm first<br>HH-06, OQ-5, wireframe 35"]
    members -- "Transfer ownership (household owner)" --> moved["Confirm, then other member is household owner; I am a plain member<br>HH-06, wireframe 36"]
    members -- "Delete household (household owner)" --> delc["Confirm: shared lists go back to their creators;<br>cannot be restored<br>HH-06, wireframe 37"]
    delc -- "cancel" --> members
    delc -- "confirm" --> deleted["No members; every shared list private to its creator again<br>HH-06, OQ-17"]
    deleted -. "creator's next app start" .-> notice["Dialog to acknowledge: household deleted,<br>my shared lists are private again<br>HH-06"]
    removed -. "removed member's next app start" .-> rnotice["Dialog to acknowledge: removed from the household,<br>my lists are mine and private<br>HH-06, wireframe 40"]
```

Leaving, removing a member, transferring ownership and deleting the household need a connection
([OQ-22](#10-new-open-questions)). When the server refuses an invite and the limit is not the reason, the app checks its
required version again (HH-02.4) and otherwise points to the phone's date and time (HH-02.5, section 8.1).

### Joining with an invite link

In a Tally that is already open the join screen shows there, not in a second copy (HH-03.8).

```mermaid
flowchart TD
    tap(["Invite link opened"]) --> installed{"App installed?"}
    installed -- "no" --> store["Web page: install Tally, then tap the link again<br>OQ-21"]
    installed -- "yes" --> auth{"Signed in?"}
    auth -- "no" --> si["Sign-in, or create account and verify email<br>AUTH-01, AUTH-05, AUTH-06"] --> net
    auth -- "yes" --> net{"Network?"}
    net -- "no" --> onet["This needs a connection<br>OQ-22<br>HH-03, SYNC-03"]
    net -- "yes" --> check{"Link valid?"}
    check -- "expired, used or revoked" --> bad["Message saying so; joins nothing<br>HH-03"]
    check -- "valid" --> other{"Already in<br>another household?"}
    other -- "yes" --> leavefirst["Message: leave that household first<br>HH-03"]
    other -- "no" --> joinscr["Join screen shows the household name<br>HH-03"]
    joinscr -- "confirm, no network" --> jnet["Message: joining needs a connection<br>HH-03, SYNC-03"]
    joinscr -- "cancel" --> nojoin["Joins nothing"]
    joinscr -- "confirm" --> member["Member; Lists shows the household's shared lists<br>HH-03, VIS-02, OQ-16"]
```

## 4. Lists and private or shared

```mermaid
flowchart TD
    lists -- "Sort and filter: All types, Plain lists, Collections,<br>in M4 also Packing lists, Trips<br>(kept on this phone)" --> ftype{"Lists, but none<br>of that type?"}
    ftype -- "no" --> fshown["Only that type, pinned first; a chip names it<br>LIST-07"] -- "tap the chip" --> lists
    ftype -- "yes" --> fnone["'No collections' or 'No plain lists', with Show all<br>LIST-07"] -- "Show all" --> lists
    lists["Lists<br>LIST-01"] -- "Create list" --> name["Enter name; type Plain (default) or Collection,<br>in M4 also Packing list or Trip,<br>cannot be changed in v1 (OQ-32)<br>LIST-02"]
    name -- "Done on the keyboard: closes it, makes no list" --> name
    name -- "type Trip, Next" --> strip["Start a trip: section 4.1<br>TRIP-01, M4"]
    open -- "Start a trip, on a packing list" --> strip
    name -- "confirm" --> nvalid{"Empty or<br>only spaces?"}
    nvalid -- "yes" --> nerr["Field error, no list<br>LIST-02"] --> name
    nvalid -- "no" --> newlist["Name trimmed; list is private, has its type and opens empty; a filter that hides it goes off<br>LIST-02, VIS-01"]
    open["Open list"] -- "Rename (creator or shared with me)" --> rn{"New name empty?"}
    rn -- "yes" --> rnerr["Old name kept, field error<br>LIST-03"]
    rn -- "no" --> renamed["New name shown everywhere, also to members<br>LIST-03, OQ-3"]
    open -- "Pin list (also a read-only list)" --> pinfull{"500 lists pinned already?"}
    pinfull -- "yes" --> pinmax["Message that no more can be pinned, nothing changes<br>LIST-05"] --> open
    pinfull -- "no" --> pinned["Pin on its row, before the unpinned lists; only I see it, also offline<br>LIST-05"]
    open -- "Unpin list" --> unpinned["Back in its usual place<br>LIST-05"]
    open -- "Archive list (also a read-only list)" --> arfull{"500 lists archived already?"}
    arfull -- "yes" --> armax["Message that no more can be archived, nothing changes<br>LIST-06"] --> open
    arfull -- "no" --> arch["Back on Lists without it, a message says where it is; pin removed; only for me, also offline<br>LIST-06"] --> lists
    lists -- "Archived row" --> arlist["Archived lists<br>LIST-06"] -- "tap a list" --> open
    open -- "Bring back (archived list, which has no Pin)" --> back["Stays on the list, with a message; on Lists again, not pinned<br>LIST-06"]
    open -- "Changes (also a read-only list)" --> chlog["The log of changes: section 5.2<br>LIST-08, M3"]
    open -- "Delete (creator or shared with me)" --> del["Confirm, naming the list and its items<br>LIST-04, OQ-10"]
    del -- "cancel" --> open
    del -- "confirm" --> dnet{"Shared list and<br>no network?"}
    dnet -- "yes" --> dconn["This needs a connection, nothing is deleted<br>LIST-04, SYNC-03"] --> open
    dnet -- "no: online, or a private list, also offline" --> dgone["List and items gone, also for members<br>LIST-04"] --> lists
    open -- "Share with household (creator, private list)" --> inhh{"In a household?"}
    inhh -- "no" --> hstep["Share disabled: you need a household to share<br>VIS-02, OQ-20"]
    inhh -- "yes" --> sconfirm["Confirm sharing this one list; needs a connection<br>VIS-02, OQ-22"]
    sconfirm -- "confirm" --> shared["Shared: every member sees it in Lists<br>VIS-02, VIS-03"]
    shared -- "Stop sharing (creator only)" --> stop["Confirm; needs a connection<br>VIS-04, OQ-22"]
    stop -- "cancel" --> shared
    stop -- "confirm" --> private["Private to the creator with all items; members lose it<br>VIS-04, OQ-2, OQ-4"]
```

What each person sees and may do on one list (VIS-01 to VIS-04; the server enforces the same, rules allow and deny
tests):

| Who | Private list | Shared list |
|---|---|---|
| List creator | everything | everything, including Stop sharing |
| Other member of the creator's household | not shown, server refuses | everything except Stop sharing and changing creator or household (OQ-2, OQ-3, VIS-04) |
| Anyone else | not shown, server refuses | not shown, server refuses |

### 4.1 Starting a trip

For M4, **owner-approved 2026-12-26** (M4-O2). Wireframes 87 to 90, 96 to 101, 106 and 112 to 114; the rules behind it are K1 to K17 in [M4](../milestones/M4.md).

```mermaid
flowchart TD
    dialog["New list, type Trip, Next<br>TRIP-01.1, wireframe 90"] --> any{"Any packing list<br>I can see?"}
    any -- "no" --> none["No packing list yet: what one is, and Create packing list<br>TRIP-01.8, wireframe 99"] -- "Create packing list" --> make["New list, type Packing list<br>PACK-01.1, wireframe 89"]
    any -- "yes" --> form["Start a trip: packing list, name, nights, people<br>TRIP-01.1, wireframes 96, 97, 113"]
    button["Start a trip, on an open packing list<br>TRIP-01.1, wireframe 91"] -- "that list is filled in" --> form
    form -- "Start trip" --> valid{"List chosen, a name, nights 1 to 365,<br>people 1 to 50?"}
    valid -- "no" --> err["An error at each wrong field, no trip<br>TRIP-01.5, wireframe 98"] --> form
    valid -- "yes" --> server{"Does the server give<br>the packing list?<br>wireframe 114"}
    server -- "yes" --> trip["The trip opens: private, every line with its number, nothing packed<br>TRIP-01.1 to TRIP-01.3"]
    server -- "no: offline, or no answer in 10 seconds" --> whole{"Whole list on<br>this phone?"}
    whole -- "yes" --> copy["The trip opens, with the message that newer changes by others are not in it<br>TRIP-01.6, wireframe 101"]
    whole -- "no" --> conn["Needs a connection, a line in the form; no trip<br>TRIP-01.6, wireframe 100"] --> form
    trip -. "Tally was stopped in that second" .-> gone["At the next start the unfinished trip is removed, and a message says so<br>TRIP-01.7, wireframe 106"]
    gone -- "Start again" --> form
```

* **Two ways in:** the type "Trip" when I create a list, and the button on an open packing list. In the dialog the button says "Next" while Trip is chosen, as a trip needs more than a name; the name typed there comes along, also when it is empty.
* **The packing list** is filled in when I come from one or have only one; otherwise I choose. The choice is a dialog like the sort order's: every packing list I can see, by name, the archived ones last and marked "Archived". One made by a newer app version (LIST-01.8) is not
  offered, and has no "Start a trip". An empty one gives an empty trip.
* **At first** (113) Trip name holds what I typed in New list, and is empty when I come from a packing list: two rows with the same name are easy to mix up on Lists. Nights and People are empty, as they cannot be changed later and a guess is easy to miss. With no packing list chosen the line under that field says "Choose a packing list"; once one is, how many items it has and who can see it.
* **After "Start trip"** (114) the button and all fields are off until the trip opens or a message shows, so a second tap makes no second trip and what I typed is what the trip gets. While the server is asked, 10 seconds at most, a line above the button says "Reading the packing list…"; there is no spinner. After a message everything can be changed again, and what I typed is still there. Back before the trip opens stops it and makes no trip. Back from the new trip goes to where I started: the packing list or Lists.
* **The message about the phone's copy** always shows when it was used, also for a private packing list. It goes by itself.
* **An unfinished trip:** the message is on the Lists screen, or on the first screen after the start, and stays until I act or dismiss it. "Start again" opens the form as at first, without a name.
* **On the Lists screen, and in Archived,** every row now starts with the icon of its type, so a trip and its packing list are told apart at a glance and the names line up. On Lists the pin stays before the arrow (03). A packing list shows how many items are on it, a trip how many are packed. The type filter has both types (LIST-07.6).
* **TalkBack:** the title is a heading. The packing list field is read as a button with its name and the chosen list, or "Choose a packing list". When "Start trip" finds errors, the focus goes to the first wrong field. The line above the button, about reading or the connection, is a polite live region.
* **At a large font** the form scrolls, and Nights and People stand under each other when they do not fit side by side.

| Where | English | Danish |
|---|---|---|
| New list: the type, and the line under it | Packing list: What you always bring on a trip | Pakkeliste: Det, du altid har med på tur |
| | Trip: A checklist made from a packing list | Tur: En tjekliste lavet ud fra en pakkeliste |
| its button while Trip is chosen | Next | Næste |
| Type filter on Lists, and the chip | Packing lists, Trips | Pakkelister, Ture |
| none of that type | No packing lists, No trips | Ingen pakkelister, Ingen ture |
| A row on Lists: packing list (plural) | 12 items | 12 ting |
| trip | 5 of 12 packed | 5 af 12 pakket |
| Title, and the button on a packing list | Start a trip | Start en tur |
| Fields | Packing list, Trip name, Nights, People | Pakkeliste, Turens navn, Nætter, Personer |
| under Nights, also below an error there | For a day trip: 1 | På en dagstur: 1 |
| under the fields | Nights and people cannot be changed later. Only you can see the trip until you share it. | Nætter og personer kan ikke ændres senere. Kun du kan se turen, indtil du deler den. |
| Button | Start trip | Start turen |
| While the server is asked | Reading the packing list… | Henter pakkelisten… |
| No list chosen: a hint at first, an error after "Start trip" | Choose a packing list | Vælg en pakkeliste |
| Errors: no name (the existing string) | Enter a name | Skriv et navn |
| nights, people | Use a number from 1 to 365; … to 50 | Brug et tal fra 1 til 365; … til 50 |
| The chosen list is gone meanwhile (the existing string) | This list is no longer available | Listen er ikke længere tilgængelig |
| No packing list, title | No packing list yet | Ingen pakkeliste endnu |
| text | A packing list is what you always bring, for example to the summer house. You write it once, and each trip starts from it. | En pakkeliste er det, du altid har med, for eksempel i sommerhus. Du skriver den én gang, og hver tur starter med den. |
| button | Create packing list | Opret pakkeliste |
| Needs a connection, in the form | This needs a connection: the whole packing list is not on this phone yet | Det kræver internetforbindelse: hele pakkelisten er ikke hentet til denne telefon endnu |
| Made from the phone's copy | Made from the packing list on this phone. Newer changes by others are not in the trip. | Lavet ud fra pakkelisten på denne telefon. Nyere ændringer fra andre er ikke med på turen. |
| Unfinished trip, with a button | “Camping in July” was not finished and has been removed | »Camping i juli« blev ikke gjort færdig og er fjernet |
| the same, its name not known | A trip was not finished and has been removed | En tur blev ikke gjort færdig og er fjernet |
| its button | Start again | Start igen |

## 5. Items

```mermaid
flowchart TD
    open["Open list, progress at the top<br>ITEM-05, OQ-9<br>plain: by name; collection: by release year, then name; or My order"] -- "Add item" --> input["Name; in a collection list also optional<br>release year and re-release year<br>ITEM-01"]
    input -- "confirm" --> iname{"Name empty?"}
    iname -- "yes" --> noadd["No item added<br>ITEM-01"] --> input
    iname -- "no, plain list" --> added
    iname -- "no, collection list" --> years{"Each year set is a whole number<br>1900 to current year + 50?"}
    years -- "no" --> yerr["Year field error<br>ITEM-01, OQ-6"] --> input
    years -- "yes" --> added["Item added, not checked unless I ticked I have it; input stays open;<br>a Missing or Have filter that would hide it goes off<br>ITEM-01, ITEM-05, OQ-19"]
    added --> input
    open -- "Edit item" --> edit["Change name, or years in a collection list,<br>same rules<br>ITEM-02"]
    edit -- "name cleared" --> keep["Old name kept, error<br>ITEM-02"]
    edit -- "year cleared" --> noyear["Item has no such year<br>ITEM-02"]
    edit -- "valid" --> saved["Saved, shown to members too<br>ITEM-02"]
    open -- "Remove item" --> rgone["Item gone at once; Undo stays until I act, dismiss it or leave the list<br>ITEM-03, OQ-10, OQ-39"]
    rgone -- "Undo" --> open
    open -- "Tap checkbox" --> toggle["I have it: checked or unchecked, stays in place, kept offline too<br>ITEM-04, OQ-7"]
    open -- "Missing or Have" --> filtered["Only unchecked or only checked items; the list opens this way next time<br>ITEM-05, OQ-8"]
    filtered -- "Tap a box: the row stays until 2 seconds after the last tap<br>ITEM-05" --> filtered
    filtered -- "Tap the active one" --> open
    open -- "Sort order, or a handle in My order" --> order["The items arranged by hand, the same for everyone: section 5.3<br>ITEM-08"]
    open -- "On a packing list or a trip" --> pack["Numbers, and Packed in place of I have it: section 5.4<br>PACK-01, TRIP-02, M4"]
    open -- "Undo or Redo" --> steps["My own changes, one at a time: section 5.1<br>ITEM-06, ITEM-07, M3"]
```

Item order is set by the list type (ITEM-05; items without a release year last, numbers in names as numbers, OQ-33) until someone chooses My order (section 5.3). Duplicate item names (OQ-11: allowed, with a quiet hint)
are not in this flow; there is no search in v1 (OQ-8).

### 5.1 Undo and redo

For M3, **owner-approved 2026-12-24** (M3-O4, 8029096135). Wireframes 46 to 51; the rules behind it are H1 to H13 in [M3](../milestones/M3.md). Redo runs through the same
diagram, with the change put back instead of taken back.

```mermaid
flowchart TD
    open["Open list, with Undo and Redo at the end of the chip row<br>ITEM-06, ITEM-07"] --> ro{"Read-only list?"}
    ro -- "yes" --> none["Neither button is shown<br>ITEM-06.9, wireframe 51"]
    ro -- "no" --> any{"A change of mine to undo?"}
    any -- "no" --> off["Undo is shown but off; Redo likewise<br>ITEM-06.4, ITEM-07.4, wireframe 46"]
    any -- "yes, tap Undo" --> known{"Can the phone tell whether someone else<br>changed the same thing since?"}
    known -- "no, offline" --> conn["Nothing changes, the step stays: needs a connection<br>ITEM-06.5, wireframe 50"]
    known -- "yes" --> left{"Anything of my change<br>left to take back?"}
    left -- "no" --> older{"An older change of mine?"}
    older -- "yes: the same tap goes on to it" --> known
    older -- "no" --> since["Nothing changes, and the message says that someone else changed it<br>ITEM-06.3, wireframe 49"]
    left -- "yes, but the list is full" --> full["Nothing changes, the step stays: this list is full<br>ITEM-06.8"]
    left -- "yes" --> conflict{"Did my change replace a version<br>I had not seen?"}
    conflict -- "no, or it has been shown" --> undone["Taken back at once, also offline; the message says what<br>ITEM-06.1, wireframe 47"]
    conflict -- "yes" --> other["The other version is shown, with who wrote it<br>SYNC-04.1, SYNC-04.4, wireframe 48"]
    other -- "Redo" --> mine["My version is back<br>SYNC-04.2"]
    other -- "Undo again, after an edit" --> undone
```

* **Where:** two icon buttons at the end of the chip row, labelled "Undo" and "Redo" for TalkBack. In the top bar they would leave room for only a few letters
  of the list name. An empty list has no chips but keeps the buttons. At a large font they go on a line of their own.
* **Messages** are snackbars that go by themselves and have no button, as Undo and Redo are always on the screen. The next tap on Undo or Redo replaces the
  message at once.
* **The message about the other version of an edit** (wireframe 48) has a button, "Redo", which does the same as the Redo button: it is the way back to my own
  version. It stays until I act, dismiss it or leave the list, like the one after a removal (owner, 2026-12-24, 8029096135; OQ-39).
* **The snackbar after a removal** (wireframe 09) stays as it is. Its Undo and the Undo button take back the same removal, once, and either one closes it.
* **Changes with nothing left to take back:** one tap passes over all of them and takes back the first one that can be (owner, 8087500540). The message is that of the change taken back, with the
  line "… changes skipped" below it. The two lines are two whole strings, each on a line of its own. The same line goes below any other message such a tap ends with (another version, a full list, needs a connection),
  and stands alone when nothing could be taken back. Only when that was a single change does the message name it, as in wireframe 49. Redo does the same.
  The line names nobody, as a move can also be skipped after a later move of my own. Not drawn as a wireframe.
* **The list does not scroll and the filter stays** when a step changes an item that is out of sight; the message names the item.
* **Offline, when older changes are not on the phone:** Undo stays on, and a tap says "This needs a connection".

Redo is **"Gentag"** in Danish (owner, 2026-12-24, 8026746539).

| When | English | Danish |
|---|---|---|
| Undo of an added item | Undone: “Heart” added | Fortrudt: »Heart« tilføjet |
| of a removed item | “Heart” is back | »Heart« er tilbage |
| of a tick | Undone: “Heart” ticked | Fortrudt: flueben sat ved »Heart« |
| of an untick | Undone: “Heart” unticked | Fortrudt: flueben fjernet ved »Heart« |
| of a new name only | Undone: “Milk” renamed to “Oat milk” | Fortrudt: »Mælk« omdøbt til »Havremælk« |
| of any other edit | Undone: “Heart” changed | Fortrudt: »Heart« ændret |
| of the list's new name (ITEM-06.11) | Undone: list renamed to “Mobiles” | Fortrudt: listen omdøbt til »Mobiles« |
| of a move in My order (ITEM-08.15) | Undone: “Milk” moved | Fortrudt: »Mælk« flyttet |
| Redo of an added item | Redone: “Heart” added | Gentaget: »Heart« tilføjet |
| of a removed item | Redone: “Heart” removed | Gentaget: »Heart« fjernet |
| of any other change | Redone: … (as at Undo) | Gentaget: … (as at Undo) |
| Conflict, only the name differs, with the button Redo / Gentag | Now showing the version from Anna: “Oat milk” | Nu vises versionen fra Anna: »Havremælk« |
| Conflict, a year differs, with the same button | Now showing the version of “Heart” from Anna | Nu vises versionen af »Heart« fra Anna |
| Redo after that, my name is back | Your version is back: “Skimmed milk” | Din version er tilbage: »Skummetmælk« |
| Redo after that, my year is back | Your version of “Heart” is back | Din version af »Heart« er tilbage |
| Redo after the second Undo | the conflict message again, with its button | konfliktbeskeden igen, med dens knap |
| Conflict, I had removed the item | “Oat milk” is back, with the changes from Anna | »Havremælk« er tilbage med ændringerne fra Anna |
| any conflict message, no name known | … from someone else | … fra en anden |
| One tap skipped changes with nothing left to take back, Undo or Redo (ITEM-06.3) | 1 change skipped: the same thing was changed later; 30 changes skipped: the same things were changed later | 1 ændring sprunget over: det samme er ændret senere; 30 ændringer sprunget over: det samme er ændret senere |
| Someone else changed it since, and nothing else is left to undo | Not undone: someone else changed “Dove” | Ikke fortrudt: en anden har ændret »Dove« |
| the same at Redo | Not redone: someone else changed “Dove” | Ikke gentaget: en anden har ændret »Dove« |
| Someone else renamed the list since (ITEM-06.11) | Not undone: someone else renamed the list | Ikke fortrudt: en anden har omdøbt listen |
| the same at Redo | Not redone: someone else renamed the list | Ikke gentaget: en anden har omdøbt listen |
| The place has changed since a move, and nothing else is left to undo (ITEM-08.15) | Not undone: the order has changed since “Milk” was moved | Ikke fortrudt: rækkefølgen er ændret, siden »Mælk« blev flyttet |
| the same at Redo | Not redone: the order has changed since “Milk” was moved | Ikke gentaget: rækkefølgen er ændret, siden »Mælk« blev flyttet |
| Cannot tell while offline, Undo or Redo | This needs a connection: someone else may have changed “Dove” | Det kræver internetforbindelse: en anden kan have ændret »Dove« |
| the same for the list's name | This needs a connection: someone else may have renamed the list | Det kræver internetforbindelse: en anden kan have omdøbt listen |
| The list is full (as today) | This list is full | Listen er fuld |

Of these messages only those of a conflict show a name (M3 H10); the log of changes (section 5.2) shows names too. Every row is one whole string per language, never put together from parts.
The messages for a number, per night, per person and packed (M4) are in section 5.4.

### 5.2 The log of changes

For M3, **a draft until the owner approves it** (M3-O9). Wireframes 57 to 71; the rules behind it are H17 to H22 in [M3](../milestones/M3.md). The log only shows
changes: nothing on it changes the list, and Undo and Redo stay on the open list (section 5.1).

```mermaid
flowchart TD
    open["Open list, menu, also on a read-only list<br>LIST-08.11, wireframe 57"] -- "Changes" --> held{"Online, or changes on this phone?"}
    held -- "no" --> nothing["Not on this phone yet, needs a connection; loads by itself when online<br>LIST-08.9, wireframe 67"]
    held -- "yes" --> any{"What does the first page give?"}
    any -- "a read failed" --> failed["Could not read the changes, Try again<br>LIST-08.12, wireframe 71"] -- "Try again" --> any
    any -- "no change to show" --> none["No changes recorded yet<br>LIST-08.10, wireframe 68"]
    any -- "changes" --> log["Changes, newest first, under a heading for each day<br>LIST-08.1 to LIST-08.4, LIST-08.8, wireframes 58, 63, 64, 69"]
    any -- "only moves so far" --> looked["Says how far back it has looked<br>LIST-08.6, wireframe 65"]
    log -- "tap a line for many in a row" --> unfold["All of them, each with its time; a tap folds them again<br>LIST-08.5, wireframe 59"]
    log --> first{"Is the first change reached?"}
    first -- "yes" --> last["Below the last line: where the log starts<br>LIST-08.6, LIST-08.7, wireframes 60 to 62"]
    first -- "no" --> older["Below the last line: Show older"]
    looked --> older
    older -- "tap" --> net{"Network?"}
    net -- "no" --> conn["Message: this needs a connection; nothing changes<br>LIST-08.9, wireframe 66"] --> older
    net -- "yes" --> found{"What does the page give?"}
    found -- "up to 20 more changes, or the end of the log" --> log
    found -- "only moves so far" --> looked
    found -- "a read failed" --> nofetch["Message: could not read older changes; the lines stay<br>LIST-08.12"] --> older
    log -- "online again, but that read failed" --> kept["The lines stay, under a notice with Try again<br>LIST-08.12, drawn as wireframe 54"]
    kept -- "Try again, and it works" --> log
    log -- "back" --> open
```

* **Where:** "Changes" in the list's menu, after Pin and Archive, which only I see, and before what changes the list for everyone. On a read-only list the menu has Pin,
  Archive and Changes. Not an icon in the top bar: the list name needs that room.
* **A line** says what was done and by whom, then the years it was about, then the time. It is not a link: only a line for many in a row can be tapped. The icon shows the kind and is silent for TalkBack.
* **Who:** "You", the name my household sees, or nobody. A line without a name never says why, as "someone who left" would be wrong after stop sharing (LIST-08.8).
* **Undo and Redo** have a line of their own with their own icon and "With Undo" or "With Redo" after the time. An item that Undo or Redo brings back was "put back", not "added".
* **A change of a kind this version does not know** says only that the item was changed; without an item's name, that something in the list was.
* **A year:** the line says "changed", or "renamed" when the name changed too, and under it what happened to each year. An added item shows its years, and "Ticked" when it was added
  with "I have it". Its release year is named ("Release year 1989"), as a bare year right above a time is easy to misread.
  Beside each other, these break to a new line only between two of them, never inside one ("Re-released 2015", also not at its hyphen).
* **Many in a row:** three or more ticks, unticks, adds or removals by one person on one day. The names are the three newest. When older ones may still be to come, the line says "several" and gives no number;
  it adds "and more" only when more than three are loaded. Unfolded, each item has its name and its time, and an added one also its years and "Ticked" under the name, as a line of its own has.
* **Days** are the phone's; "Today" and "Yesterday", then the weekday and the date, with the year when it is not this one. Days, dates and times have the format of the app's language, times in 12 or 24 hours as the phone is set.
* **Not sent yet:** my own changes that wait for a connection come first under this heading, without a time: they get it when they are sent. For "many in a row" the heading counts as a day.
  A line follows its change while the log is open: once it is sent it gets its time and moves under its day, and if it is refused it goes. That is no extra read, as the open list listens to my own changes anyway.
* **Loading:** nothing under the top bar, as on the open list. While older ones load, "Show older" is off; the lines stay and do not jump. When the first page is only moves,
  "No changes to show back to …" stands there alone, above "Show older".
* **Offline:** the bar at the top (proposed, M2-O11: at the bottom, section 6) says that changes may be missing, in place of the usual one. Back online with the log open, it reads the newest changes again once by itself, and the bar goes. The lines stay until the answer is there.
* **A read that fails** while the phone is online: refused also the second time (M3 H20), a server error, or no answer in 10 seconds, which is all that a used-up daily limit shows. One person's changes that cannot be
  read fail the whole page, as the others alone could have gaps nobody sees. Lines that are on the screen always stay:
  * *Nothing on the screen yet:* a full screen with "Try again" (71). It works like the full error of Lists (section 8), drawn as the empty states are. "No changes recorded yet" never shows then.
  * *The read after being offline:* the lines stay, my unsent ones too. In place of the offline bar a notice stands above them, "Some changes could not be loaded" with "Try again", which looks and retries like the
    one on Lists (54, 55). The offline bar is fixed (proposed, M2-O11: at the bottom, section 6), but the notice is the first item of the scrolling log, above the list's name, and scrolls away with the lines as on Lists (owner, 8060436741). "Show older" is gone until that works, as the lines may have gaps; offline again, the bar and "Show older" are back as in 66.
  * *"Show older":* a message, and the button works again.
* **What others change** while the log is open shows when it is opened again, and so does what I change on another phone. When I lose the list, the log and the list close with the message there is today (SYNC-02).
* **TalkBack:** the day headings and "Not sent yet" are headings; a line is read as one: what was done, the years, the time. A line for many in a row says whether it is folded, in the system's words. After "Show older"
  the focus goes to the first new line. "No changes to show back to …", the text of 71 and the notice are polite live regions.

The words for a tick are those of the messages in section 5.1 ("ticked", "flueben"), which are approved. One line of the table is three texts in each language: for me, with a name, and without one.

| Change | English: me / with a name / no name | Danish: me / with a name / no name |
|---|---|---|
| Added | You added “Milk” / Anna added “Milk” / “Milk” was added | Du tilføjede »Mælk« / Anna tilføjede »Mælk« / »Mælk« blev tilføjet |
| Put back with Undo or Redo | You put “Milk” back / Anna put “Milk” back / “Milk” was put back | Du lagde »Mælk« tilbage / Anna lagde »Mælk« tilbage / »Mælk« blev lagt tilbage |
| Removed | You removed “Milk” / Anna removed “Milk” / “Milk” was removed | Du fjernede »Mælk« / Anna fjernede »Mælk« / »Mælk« blev fjernet |
| Ticked | You ticked “Milk” / Anna ticked “Milk” / “Milk” was ticked | Du satte flueben ved »Mælk« / Anna satte flueben ved »Mælk« / Der blev sat flueben ved »Mælk« |
| Unticked | You unticked “Milk” / Anna unticked “Milk” / “Milk” was unticked | Du fjernede fluebenet ved »Mælk« / Anna fjernede fluebenet ved »Mælk« / Fluebenet ved »Mælk« blev fjernet |
| Renamed, also with a year | You renamed “Milk” to “Oat milk” / Anna renamed “Milk” to “Oat milk” / “Milk” was renamed to “Oat milk” | Du omdøbte »Mælk« til »Havremælk« / Anna omdøbte »Mælk« til »Havremælk« / »Mælk« blev omdøbt til »Havremælk« |
| A year only, or an unknown kind | You changed “Heart” / Anna changed “Heart” / “Heart” was changed | Du ændrede »Heart« / Anna ændrede »Heart« / »Heart« blev ændret |
| An unknown kind without an item's name | You changed something in the list / Anna changed something in the list / Something in the list was changed | Du ændrede noget på listen / Anna ændrede noget på listen / Noget på listen blev ændret |
| The list renamed | You renamed the list from “Food” to “Shopping” / Anna renamed the list from “Food” to “Shopping” / The list was renamed from “Food” to “Shopping” | Du omdøbte listen fra »Mad« til »Indkøb« / Anna omdøbte listen fra »Mad« til »Indkøb« / Listen blev omdøbt fra »Mad« til »Indkøb« |
| Many ticks (plural) | You ticked 12 items / Anna ticked 12 items / 12 items were ticked | Du satte flueben ved 12 ting / Anna satte flueben ved 12 ting / Der blev sat flueben ved 12 ting |
| Many unticks (plural) | You unticked 12 items / Anna unticked 12 items / 12 items were unticked | Du fjernede fluebenet ved 12 ting / Anna fjernede fluebenet ved 12 ting / Fluebenet blev fjernet ved 12 ting |
| Many added (plural) | You added 12 items / Anna added 12 items / 12 items were added | Du tilføjede 12 ting / Anna tilføjede 12 ting / 12 ting blev tilføjet |
| Many removed (plural) | You removed 12 items / Anna removed 12 items / 12 items were removed | Du fjernede 12 ting / Anna fjernede 12 ting / 12 ting blev fjernet |
| Many ticks, not all loaded | You ticked several items / Anna ticked several items / Several items were ticked | Du satte flueben ved flere ting / Anna satte flueben ved flere ting / Der blev sat flueben ved flere ting |
| Many unticks, not all loaded | You unticked several items / Anna unticked several items / Several items were unticked | Du fjernede fluebenet ved flere ting / Anna fjernede fluebenet ved flere ting / Fluebenet blev fjernet ved flere ting |
| Many added, not all loaded | You added several items / Anna added several items / Several items were added | Du tilføjede flere ting / Anna tilføjede flere ting / Flere ting blev tilføjet |
| Many removed, not all loaded | You removed several items / Anna removed several items / Several items were removed | Du fjernede flere ting / Anna fjernede flere ting / Flere ting blev fjernet |

| Where | English | Danish |
|---|---|---|
| Menu entry and title | Changes | Ændringer |
| Under many in a row: exactly three | “Milk”, “Bread”, “Eggs” | »Mælk«, »Brød«, »Æg« |
| more than three (plural) | “Milk”, “Bread”, “Eggs” and 9 more | »Mælk«, »Brød«, »Æg« og 9 til |
| more than three, not all loaded | “Milk”, “Bread”, “Eggs” and more | »Mælk«, »Brød«, »Æg« og flere |
| their time, when the first and the last differ | 08:40–08:52 | 08.40–08.52 |
| Under a line: a year changed | Release year changed from 1968 to 1986 | Udgivelsesår ændret fra 1968 til 1986 |
| a year that was not there | Release year set to 1986 | Udgivelsesår sat til 1986 |
| a year taken away | Release year 1991 removed | Udgivelsesår 1991 fjernet |
| the same for the other year | Re-release year changed from 2015 to 2016 | Genudgivelsesår ændret fra 2015 til 2016 |
| | Re-release year set to 2021 | Genudgivelsesår sat til 2021 |
| | Re-release year 2021 removed | Genudgivelsesår 2021 fjernet |
| Under an added item: its release year | Release year 1989 | Udgivelsesår 1989 |
| its re-release year (the existing string) | Re-released 2015 | Genudgivet 2015 |
| added with "I have it" | Ticked | Flueben sat |
| After the time | With Undo | Med Fortryd |
| | With Redo | Med Gentag |
| Headings | Today | I dag |
| | Yesterday | I går |
| | Not sent yet | Ikke sendt endnu |
| Button | Show older | Vis ældre |
| Only moves found | No changes to show back to 3 December, 14:05. | Ingen ændringer at vise tilbage til 3. december kl. 14.05. |
| The end, for a member who did not create the list, when it had recorded changes before the share (`historyPrivate`, M3 H19) | The list was shared on 1 December 2026. You see only changes made since then. | Listen blev delt 1. december 2026. Du ser kun ændringer, der er lavet siden. |
| The end, for everyone else | The log starts on 20 November 2026. Nothing older was recorded. | Loggen begynder 20. november 2026. Der er ikke registreret noget ældre. |
| After either, and when there are no changes | Changes made in an older version of Tally can be missing. | Ændringer, der er lavet i en ældre version af Tally, kan mangle. |
| The creator's divider | Only you can see the changes below. They were made before the list was shared on 1 December 2026. | Kun du kan se ændringerne herunder. De er lavet, før listen blev delt 1. december 2026. |
| Offline bar | Offline: some changes may be missing | Offline: nogle ændringer kan mangle |
| Show older while offline (the existing string) | This needs a connection | Det kræver internetforbindelse |
| Offline, nothing on the phone | The changes of this list are not on this phone yet. Loading them needs a connection. | Listens ændringer er ikke hentet til denne telefon endnu. Det kræver internetforbindelse. |
| The first page could not be read | Could not read the changes | Kunne ikke hente ændringerne |
| its button (the existing string) | Try again | Prøv igen |
| The read after being offline failed, lines on the screen | Some changes could not be loaded | Nogle ændringer kunne ikke hentes |
| its button (the existing string) | Try again | Prøv igen |
| Older ones could not be read | Could not read older changes. Try again. | Kunne ikke hente ældre ændringer. Prøv igen. |
| No changes, title | No changes recorded yet | Ingen ændringer registreret endnu |
| No changes, text | Here you will see what is added, renamed, ticked or removed, who did it and when. | Her kan du se, hvad der bliver tilføjet, omdøbt, får flueben eller bliver fjernet, hvem der gjorde det og hvornår. |

With no changes, whoever would see the sentence about the share at the end sees it here too, before the one about older versions. A list that was shared before anything was recorded has no such sentence: its
log starts for everyone at the first record, and an empty one names no date.
Every text is one whole string per language and case. Only separate facts stand side by side with a middle dot: years, "Ticked", the time and "With Undo".

### 5.3 My order

**Owner-approved** (M2-O5, comment 8062555976 on #1542; Undo and Redo of a move are for M3). Wireframes 72 to 86; the rules behind it are in section 9 of [M2](../milestones/M2.md).

```mermaid
flowchart TD
    sorted["Open list, by name or by release year<br>ITEM-05, ITEM-08.1"] -- "menu, Sort order; not on a read-only list" --> choice["Two choices, the current one marked<br>ITEM-08.2, ITEM-08.3, ITEM-08.11, wireframes 72, 73"]
    choice -- "My order" --> first{"Chosen on this<br>list before?"}
    first -- "yes" --> hand["My order, with a handle on each row; everyone sees the same<br>ITEM-08.2, ITEM-08.6, wireframes 74, 75"]
    first -- "no" --> whole{"Whole list on<br>this phone?"}
    whole -- "yes, also offline: looks as the list did" --> hand
    whole -- "no" --> conn["Nothing changes: needs a connection<br>ITEM-08.8, wireframe 81"] --> sorted
    hand -- "menu, Sort order, the other choice" --> back["By name or by release year again, for everyone; My order is kept<br>ITEM-08.3"] --> sorted
    hand -- "tap a handle, or an action of TalkBack or a switch" --> menu["To the top, up, down or to the bottom, only what is possible<br>ITEM-08.5, wireframes 76 to 78"]
    hand -- "drag a handle" --> drag["The row follows the finger, the others make room<br>ITEM-08.4, wireframe 79"]
    menu --> moved["Shown at once, also offline, and sent to everyone; it lands next to the items I see<br>ITEM-08.8 to ITEM-08.10"]
    drag -- "drop" --> moved --> hand
    hand -- "Undo or Redo" --> undo["The move is taken back or made again: section 5.1<br>ITEM-08.15, wireframes 82 to 84, M3"]
```

* **Where the choice is:** "Sort order" in the list's menu, with the current one under it, first among what changes the list for everyone. Not an icon in the top bar, which would take room from the list's name for something chosen
  once or twice per list, and not in the chip row, which is full with Missing, Have, Undo and Redo. It is there on an empty list too.
* **The choice** opens a dialog like the list type's. A tap chooses at once and closes it; "Cancel" or the marked one changes nothing. On a shared list it says that the order is the same for everyone.
  Its title is one word in Danish: when it is too wide for the dialog (large font, narrow phone), it takes the next smaller title style that fits, and never breaks inside the word (86).
* **Messages:** choosing My order on a shared list says who it applies to. On a private list, and on going back, there is none, as the list itself shows it. The others' screens follow without a message.
* **The handle** is at the end of the row, at least 48 dp at every font size, and the name wraps before it. Tapping the rest of the row still edits. No handle: a read-only list (80), only one row shown, or My order chosen
  but its order not yet on this phone (offline): the list then shows as sorted by name or year, My order is marked in the dialog, and the order comes by itself when online.
* **Missing or Have on:** the handles are there, and a move goes past the hidden items, so each tap shows a change.
* **The menu of the handle** starts at the handle's lower edge, or ends at its upper edge when there is no room below, and the handle has the primary colour while it is open, so it is clear which item it moves. It closes after a move, and the row stays in view.
* **Dragging:** only the handle starts it. Add item is hidden while a row is held, as it stands where a drag to the bottom ends. Near an edge the list scrolls. The changes of others wait until the drop. When someone else removes the item meanwhile, the drag ends with "This item was removed" (the existing text).
  It works with animations turned off.
* **Undo of a move** whose item is gone since: "Not undone: someone else changed …", as for any change (section 5.1). Choosing the sort order is not undone.
* **TalkBack:** the handle is a button named for its item. The four moves are actions of the row too, only the possible ones. After a move it says the name and the new number among the rows shown, and stays on the row. In the dialog
  the marked choice is read as selected.

| Where | English | Danish |
|---|---|---|
| Entry in the list's menu, and the dialog's title | Sort order | Rækkefølge |
| The choices: plain list | By name | Efter navn |
| collection | By release year | Efter udgivelsesår |
| every list | My order | Min rækkefølge |
| under My order | Move items with the handle at the end of each row. New items go last. | Flyt ting med håndtaget sidst i hver række. Nye ting kommer nederst. |
| on a shared list | The sort order is the same for everyone who can see this list. | Rækkefølgen er den samme for alle, der kan se listen. |
| its button (the existing string) | Cancel | Annuller |
| My order chosen on a shared list | “My order” applies to everyone who can see this list | »Min rækkefølge« gælder for alle, der kan se listen |
| The first choice, and the phone does not hold the whole list | This needs a connection: the whole list is not on this phone yet | Det kræver internetforbindelse: hele listen er ikke hentet til denne telefon endnu |
| The menu of the handle, and the actions of the row | Move to top | Flyt øverst |
| | Move up | Flyt op |
| | Move down | Flyt ned |
| | Move to bottom | Flyt nederst |
| TalkBack, the handle | Move Milk | Flyt Mælk |
| TalkBack, after a move | Milk, 3 of 12 | Mælk, 3 af 12 |

Every text is one whole string per language. The messages for Undo and Redo of a move are in the table of section 5.1.

### 5.4 Packing lists and trips

For M4, **owner-approved 2026-12-26** (M4-O2). Wireframes 91 to 95, 102 to 105 and 107 to 111. Both are lists: what sections 4 to 6 say holds for them too, except for what is here.

```mermaid
flowchart TD
    pl["Open packing list: no boxes, no filter; under each name how it is counted<br>PACK-01.1, wireframes 91, 92"] -- "Add item, or tap a row" --> line["Name, number, Per night, Per person<br>PACK-01.2 to PACK-01.4, wireframes 93, 94"]
    line -- "number not 1 to 999, or nights not 1 to 365" --> lerr["Field error, nothing saved<br>PACK-01.2, PACK-01.3, wireframe 95"] --> line
    line -- "Add or Save" --> pl
    pl -- "Start a trip" --> start["Section 4.1<br>TRIP-01, wireframe 96"] --> tr["Open trip: nights and people at the top, each number in front of its name<br>TRIP-02.1, wireframe 102"]
    tr -- "tap the box" --> tick["Packed: all of that line; stays in place, everyone sees it<br>TRIP-02.2"] --> tr
    tr -- "Not packed or Packed" --> only["Only those; Everything is packed when none is left<br>TRIP-02.7, wireframes 103, 104"] -- "tap the active one" --> tr
    tr -- "Add item, or tap a row" --> tline["Name, number 1 to 9,999, Packed; only this trip changes<br>TRIP-02.3, wireframe 105"] --> tr
    tr -- "Undo or Redo" --> undo["My own changes, never what the start put in: section 5.1<br>TRIP-02.4, wireframes 107 to 109"]
```

* **How a line is counted** stands under its name on a packing list, with nothing there when it is just 1. A number that is the same for every trip is "8 in all", so it is not read as per person.
* **The sheet of a packing list** has the number 1 and neither box ticked at first. "Lasts how many nights" is there only while Per night is ticked, and says 1. Under the boxes a line works out one example, always with 10 nights and 4 people, once a box is ticked and the numbers are right:
  it shows what the boxes do, and that a part of a period counts as a whole one. After Add everything is back as at first. The quiet hint "Already in this list" is as today.
  When the sheet does not fit, with the keyboard open or at a large font, it scrolls and its buttons stay in view.
* **"Start a trip"** stands where the filter is on other lists, as a packing list has none. "Add item" stays the main button.
* **On a trip** the number is in front of the name, only when it is more than 1. It is not at the end of the row, where "Add item" would cover it on some rows and make them look like 1. The numbers have a column of their own, as wide as the widest one on the trip, also while a filter is on, so the names line up; without any number there is no column. A long name wraps beside its number (110). A new trip is sorted by name, also when its packing list is in My order. Two lines under the name of the trip: the type, the nights and the people; then the progress and who can see it.
* **Undo on a new trip is off:** a trip that was started by mistake is deleted. The log of changes (section 5.2) does not hold the start either: it says "No changes recorded yet" until the first change.
* **Packed never conflicts,** as a tick never does (M3 H3), so only a number, per night and per person have a conflict message. It gives the whole text as it is on the row, and the number alone on a trip.
* **TalkBack:** a row of a packing list is read as one: the name, then how it is counted. The box of a trip is "Packed: Socks, 20", and the row's own number is then silent.

| Where | English | Danish |
|---|---|---|
| Under a name: one number for every trip | 8 in all | 8 i alt |
| per person | 2 per person | 2 pr. person |
| per night | 2 per night | 2 pr. nat |
| per so many nights (plural) | 1 per 7 nights | 1 pr. 7 nætter |
| both | 1 per night, per person | 1 pr. person pr. nat |
| both, so many nights (plural) | 1 per 7 nights, per person | 1 pr. person pr. 7 nætter |
| Sheet of a packing list | Number, Per night, Lasts how many nights, Per person | Antal, Pr. nat, Nok til hvor mange nætter, Pr. person |
| the example | For example 10 nights and 4 people: 40 | For eksempel 10 nætter og 4 personer: 40 |
| Errors | Use a number from 1 to 999; … to 365; on a trip … to 9,999 | Brug et tal fra 1 til 999; … til 365; på en tur … til 9.999 |
| Empty packing list | Add what you always bring. Each item can count per night and per person. | Tilføj det, du altid har med. Hver ting kan tælles pr. nat og pr. person. |
| At the top of a trip (plurals) | Trip · 5 nights · 4 people; 5 of 12 packed | Tur · 5 nætter · 4 personer; 5 af 12 pakket |
| The two buttons, and the box | Not packed, Packed | Ikke pakket, Pakket |
| TalkBack, the box; without its number when that is 1 | Packed: Socks, 20 | Pakket: Sokker, 20 |
| Nothing to show with a button on | Everything is packed; Nothing is packed yet | Alt er pakket; Intet er pakket endnu |
| Undo of a number, per night or per person: packing list | Undone: “Towels” changed to 3 per person | Fortrudt: »Håndklæder« ændret til 3 pr. person |
| the same, back to just 1 | Undone: “Towels” changed to 1 in all | Fortrudt: »Håndklæder« ændret til 1 i alt |
| trip | Undone: “Socks” changed to 24 | Fortrudt: »Sokker« ændret til 24 |
| Undo of packed | Undone: “Tent” packed | Fortrudt: »Telt« pakket |
| of not packed any more | Undone: “Tent” marked as not packed | Fortrudt: »Telt« markeret som ikke pakket |
| Redo of any of these | Redone: … (as at Undo) | Gentaget: … (as at Undo) |
| Conflict, with the button Redo / Gentag: packing list | Now showing the version from Anna: “Towels”, 3 per person | Nu vises versionen fra Anna: »Håndklæder«, 3 pr. person |
| trip | Now showing the version from Anna: “Coffee filters”, 6 | Nu vises versionen fra Anna: »Kaffefiltre«, 6 |
| Redo after that | Your version is back: “Coffee filters”, 12 | Din version er tilbage: »Kaffefiltre«, 12 |
| Log of changes, under a changed item: packing list | Changed from 2 per person to 3 per person | Ændret fra 2 pr. person til 3 pr. person |
| trip | Number changed from 10 to 12 | Antal ændret fra 10 til 12 |
| packed: me / with a name / no name | You packed “Tent” / Anna packed “Tent” / “Tent” was packed | Du pakkede »Telt« / Anna pakkede »Telt« / »Telt« blev pakket |
| not packed any more | You marked “Tent” as not packed / Anna marked “Tent” as not packed / “Tent” was marked as not packed | Du markerede »Telt« som ikke pakket / Anna markerede »Telt« som ikke pakket / »Telt« blev markeret som ikke pakket |
| many of them (plural); "several" as in section 5.2 | You packed 12 items / Anna packed 12 items / 12 items were packed | Du pakkede 12 ting / Anna pakkede 12 ting / 12 ting blev pakket |

Every text is one whole string per language and case. How a line is counted is such a string of its own; the messages and the log take it whole, as they take a name. When a name changed in the same step, and in every other case, the texts of sections 5.1 and 5.2 hold.
The lines for the log are here so that the words are approved once; M4-04.1 settles what the log holds for these lists.

## 6. Offline and sync

The user does nothing to sync (SYNC-01). A small banner shows the offline and waiting states (OQ-14).

**Proposed (M2-412, issue #1942; a draft, not owner-approved: M2-O11; wireframes 115 to 127).** Until it is approved and
built, the banner above stays as it is.

* **Online, a change waits** (past the limit of M2-411): no bar. A cloud with a small clock stands in the top bar of the
  open list, also while its items are not read yet, of Lists and of Archived lists, before the other actions, which stay
  where they are. No row moves when it comes or goes. The list name has 48 dp less while it shows: at normal font about
  18 letters fit beside it on a 360 dp phone and 22 on a 411 dp one, at 200 % about 8 to 10 on 360 dp against 11 to 13
  without it (measured by the design review; the drawn phone is narrower, 344 dp). The log of changes shows no icon, as
  its bar says nothing of waiting changes today (115, 117, 118, 122, 124). The other sign drawn, an arrow up, can be read
  as a button that uploads (127).
* **A tap** shows "Changes are waiting to be sent" / "Ændringer venter på at blive sendt" under the icon. A tap
  elsewhere, Back or the icon going away closes it; no timer does (116).
* **Offline:** the bar, with the words it has today, lies over the bottom of the screen on the open list, Lists,
  Archived lists and the log of changes. The list keeps its height, and the empty room under its last row is at all times
  the room there is today (112 dp on the open list) plus the height of the bar at the current text size, so the rows never
  move, also at the end of a list (125, 126). An open message, such as the one with Undo, can still cover part of the last
  row until it is closed, as today. A centred message (an empty list, a list not on this phone) stands still too: it is placed as if there were
  no bar, and where it is too long for that it can be scrolled clear of the bar. The Add item and Create list buttons and
  the messages with Undo stand above the bar, so the buttons move up and down with it (119, 121, 123). The price of the
  room: some more empty space at the very end of a list, also online. A row that is moved into view or gets the focus is
  not left under the bar. The other choice drawn, to keep the bar at the top and always keep its room, costs an empty band
  while online (120).
* **TalkBack:** the icon is a button whose name is the text above, with the same words in both languages as the bar has
  today. It is read once, politely, for each wait: when the icon appears, not again on the next screen while the same
  wait goes on, and nothing when it goes. A double tap opens the text, which is not read a second time. The offline bar is read when it appears, as today, and comes last in the order of the screen.
* **Not only colour:** the icon is a shape of its own (the offline bar has the cloud with a line through it and words).
* **Texts:** none is new.

```mermaid
stateDiagram-v2
    [*] --> Online
    Online --> Offline: network lost
    Offline --> Offline: create list, add, edit, remove, check (shown at once, SYNC-01), sort order and moves (ITEM-08.8), undo and redo (M3, ITEM-06.5), start a trip from a list this phone holds whole (M4, TRIP-01.6)
    Offline --> Sending: network back
    Sending --> Online: changes saved, members get them (SYNC-01)
    Online --> Online: change from a member appears by itself (SYNC-02)
    Sending --> ItemGone: edited item was deleted meanwhile
    ItemGone --> Online: item stays deleted, short message (SYNC-02)
    Sending --> AccessLost: list deleted, unshared, left with its creator, household deleted, or I was removed
    Online --> AccessLost: same while the list is open
    AccessLost --> Online: leave the list, unsent edits dropped, short message (SYNC-02)
    note right of Offline
        Needs a connection, SYNC-03:
        first sign-in, create account, verify,
        reset or change password, invite link, join,
        household actions, create invite, share
        and stop sharing (OQ-22), delete a shared list, delete account,
        two-step on or off. Banner: OQ-14.
    end note
```

Two members editing the same field: last write wins; different fields are both kept (SYNC-02).

```mermaid
sequenceDiagram
    participant A as Member A
    participant S as Firestore
    participant B as Member B
    A->>S: check item (SYNC-02)
    S-->>B: item checked, no refresh needed (SYNC-02)
    A->>S: rename item to X
    B->>S: rename same item to Y, a moment later
    S-->>A: Y, last write wins (SYNC-02)
    S-->>B: Y
```

When neither had seen the other's change, the one whose version won can look at the other one (SYNC-04, M3, wireframe 48). Before both, the item was W:

```mermaid
sequenceDiagram
    participant A as Member A
    participant S as Firestore
    participant B as Member B
    A->>S: rename W to X, offline until now
    B->>S: rename W to Y, offline until now, a moment later
    S-->>A: Y, last write wins (SYNC-02)
    B->>S: Undo: X, with "the version from A" (SYNC-04.1)
    alt Redo
        B->>S: Y again (SYNC-04.2)
    else Undo again
        B->>S: W, from before both (SYNC-04.3)
    end
```

If A changes the name again before B taps Undo, B's Undo passes over that change and says so: Undo never writes over someone else's later change (ITEM-06.3).

## 7. Language

```mermaid
flowchart TD
    start(["App starts"]) --> picked{"Language picked for this app?<br>LANG-02"}
    picked -- "yes" --> use["Use it: English or Danish"]
    picked -- "no" --> phone{"Phone set to Danish?<br>LANG-01"}
    phone -- "yes" --> da["Danish, also plurals"]
    phone -- "no" --> en["English"]
    switch["Switch language: Android per-app language setting only, OQ-12"] --> back["Back in the app: every screen in the new language,<br>lists unchanged, no reinstall<br>LANG-02"]
    use --> names["List and item names shown as typed, never translated<br>LANG-01"]
    da --> names
    en --> names
```

## 8. Empty and error states

```mermaid
flowchart LR
    subgraph empty ["Empty states"]
        e1["Lists: explains lists, offers Create list;<br>before the server has answered: no lists on this phone yet<br>LIST-01"]
        e2["Open list: offers Add item<br>ITEM-05"]
        e3["Household, none yet: create one or use an invite link<br>HH-01, HH-03"]
        e4["Changes: no changes recorded yet; offline, not on this phone yet<br>wireframes 67, 68<br>LIST-08, M3"]
        e5["Start a trip: no packing list yet, offers to make one<br>wireframe 99<br>TRIP-01, M4"]
    end
    subgraph field ["Field errors, nothing saved"]
        f1["Household name empty<br>HH-01"]
        f2["List name empty<br>LIST-02, LIST-03"]
        f3["Item name empty<br>ITEM-01, ITEM-02"]
        f4["Year outside 1900 to current year + 50<br>ITEM-01, OQ-6"]
        f5["Email not valid, or password under 12<br>AUTH-05, AUTH-08"]
        f6["A number, nights or people out of range, or no packing list chosen<br>wireframes 95, 98<br>PACK-01, TRIP-01, TRIP-02, M4"]
    end
    subgraph msg ["Messages"]
        m1["Needs a connection<br>AUTH-01, HH-03, SYNC-03"]
        m2["Invite expired, used or revoked<br>HH-03"]
        m3["Leave your household first<br>HH-03"]
        m4["Item was removed by someone else<br>SYNC-02"]
        m5["List no longer available<br>SYNC-02"]
        m6["Dialog: household deleted, your lists are private again<br>HH-06"]
        m7["Wrong email or password; too many tries, try again later<br>AUTH-07, AUTH-09"]
        m8["If an account exists, we sent an email<br>AUTH-08"]
        m9["Email not verified yet<br>AUTH-06"]
        m10["On check your email: if you already have an account,<br>no new email is sent, sign in the way you created it<br>AUTH-06, AUTH-10"]
        m11["Undo and Redo: what was undone, the other version, changed by someone else,<br>needs a connection: the texts are in section 5.1<br>ITEM-06, ITEM-07, SYNC-04, M3"]
        m12["Changes: some may be missing offline, Show older needs a connection, a read failed: section 5.2<br>LIST-08, M3"]
        m13["Start a trip: the packing list needs a connection, made from the phone's copy,<br>an unfinished trip was removed: section 4.1<br>TRIP-01, M4"]
    end
    subgraph read ["Lists could not be read"]
        r1{"Any list to show<br>from the other read?"}
        r2["Lists, with the notice above them and Try again<br>wireframes 54 to 56<br>LIST-01"]
        r3["Full screen: Could not read your lists, Try again<br>LIST-01"]
        r1 -- "yes" --> r2
        r1 -- "no" --> r3
    end
```

"This needs a connection" on a form, and on sign-in (wireframe 01), is a line in the error colour inside the form or
dialog, never a snackbar (SYNC-03; owner decision 2026-12-23, issue #786). Change password, Edit your name (43) and the
delete-account dialogs (from Account and at the start) show it this way, and so does Start a trip (100, M4). This rule does not cover sharing from a list
(wireframe 33), deleting a shared list (a snackbar, as sharing; LIST-04), the first choice of My order (81), export or verify email (27), which keep their snackbar.

The Lists screen reads two queries: my own lists and the lists shared with my household. When one fails (refused, or a
server error) and the other gives lists, a notice stands above them (LIST-01.9 to LIST-01.15, issue #1284):

| | English | Danish |
|---|---|---|
| Notice | Some lists could not be loaded | Nogle lister kunne ikke hentes |
| Button (the existing string) | Try again | Prøv igen |

* **Place and look:** the first item of the scrolling list, under the offline bar when that shows (proposed, M2-O11: the
  bar is at the bottom, section 6): a card with the error
  icon, the text and a text button under it at the end, in the error container colours (built like the existing
  too-many-attempts card, `TooManyAttemptsCard`, but with the corners of the list rows; the icon is centred on the
  first line of the text at every font scale). With no list of the chosen type (LIST-07.4) it stands above that
  message, below the type chip. Rows, sort, type filter and Create list work as always.
* **Removed, or household deleted:** a refused read of the household's lists first checks the membership (HH-06.10).
  The notice waits for that check and does not show when the answer is the removed or the household-deleted dialog
  (HH-06.7, HH-06.8). If the check fails or finds nothing, the notice shows.
* **Offline:** a list the phone holds is not a failed read, however old, so offline alone shows the offline bar and no
  notice. A read that failed stays marked until the server answers a new one; what the phone holds is not enough, as
  it may lack the very lists that failed.
* **Retrying:** "Try again" starts both reads again. The button is off until the server has answered both or one has
  failed, for one second at least and 10 seconds at most; the notice and the rows stay, so the notice does not blink off
  and on. Without a network the button works again after the one second, so that a tap is always seen. No spinner, and
  no new text.
* **Going away:** a failed read does not start again on its own, and there is no timer that retries. A new read starts
  on "Try again", on coming back to the app after more than a few seconds away, when the household changes and at the
  next start. When the server answers it, the notice goes, with no message.
* **TalkBack:** the notice text is a polite live region, read when it appears and again when a retry ends without success,
  not when it is scrolled back into view. The icon is silent. The order is the top bar, the offline bar, the type chip
  when it shows, the text, "Try again", the lists (proposed, M2-O11: the offline bar comes last instead).
* **Beside the other states:** with no list to show, also after a retry, the screen is the full error state instead
  (issue #862), and the empty state (LIST-01.3) never shows after a failed read.

The log of changes (M3, section 5.2) does the same: a full error with "Try again" when there is nothing to show, drawn as the empty states are (wireframe 71), and a
notice like this one above the changes that are already on the screen (LIST-08.12).

While the server has not answered and the phone holds none of my lists, the Lists screen does not say "No lists yet"
(LIST-01.16). Offline or on a silent connection it says this instead, under the offline bar when that shows (proposed, M2-O11: the
bar is at the bottom), with
"Create list" as always:

| English | Danish |
|---|---|
| No lists on this phone yet. Tally looks again when you are online. | Ingen lister på denne telefon endnu. Tally ser efter igen, når du er online. |

Items I changed that others removed are named outside their list, one message for each name, at most three per list; one more message counts the items after them
(SYNC-02.8, owner decision 8087343121 on #1589). It is a plural in each language, with the count and the list's name:

| | One | Other |
|---|---|---|
| English | 1 more item was removed from Groceries | 12 more items were removed from Groceries |
| Danish | 1 anden ting er fjernet fra Indkøb | 12 andre ting er fjernet fra Indkøb |

No error is shown when the account picker is cancelled (AUTH-01). Danish text must fit on every screen (LANG-01) and
30 or more items must scroll with nothing cut off (ITEM-05).

### 8.1 Texts of code review 4

**Owner-approved 2026-12-26** (M2-O6, comment 8103976316 on #1704); the texts were asked for in 8089093813 on #1589.

| | English | Danish | Where | Row |
|---|---|---|---|---|
| 1 | Signing in… | Logger ind… | A line under the button on Sign-in and Email sign-in, from the tap (with Google: once the account is picked) until the next screen or an error (AUTH-07.6) | M2-373 |
| 2 | The email could not be sent. Tap Send again. | E-mailen kunne ikke sendes. Tryk på Send igen. | Verify email, in place of "We sent a link to …", until "Send again" has worked or the app is started again (AUTH-06.9) | M2-373.1 |
| 3 | You were signed out. Sign in again. | Du er blevet logget ud. Log ind igen. | A line above the buttons of Sign-in, until someone signs in (AUTH-02.2) | M2-374 |
| 4 | Changes that were not sent are lost. | Ændringer, der ikke var sendt, er gået tabt. | After text 3, only when the phone knew of such changes (AUTH-02.3) | M2-374 |
| 5 | Your phone is out of storage. The change was not saved. | Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt. | The short message at the bottom, on the open list and Lists (SYNC-01.6), and where a list is shared or the name is saved (SYNC-01.7) | M2-375, M2-372.1 |
| 6 | The invite could not be made. Check that your phone's date and time are right, then try again. | Invitationen kunne ikke oprettes. Tjek, at telefonens dato og klokkeslæt er rigtige, og prøv igen. | The short message on Household, when the server refused the invite, the limit is not the reason and the app is not too old (HH-02.5) | M2-376 |

TalkBack reads each one when it appears.

### 8.2 Texts of code review 5

**Owner-approved 2026-12-27** (M2-O8, comments 8114871132 and 8114890318 on issue 1704; asked for by 8103932019 on #1704). First what the screens say, then changes to the privacy text.

| | English | Danish | Where | Row |
|---|---|---|---|---|
| 1 | Fetching the items… | Henter tingene… | Open list, where the items will be: from one second after it was opened until they show or the connection is lost (ITEM-05.11). The list's name shows at once (ITEM-05.10) | M2-384.1 |
| 2, one | The list is full: 1 item was not added | Listen er fuld: 1 ting blev ikke tilføjet | The short message on the open list, in place of "This list is full", when the server refuses items that I added, for example offline (SYNC-02.9) | M2-386 |
| 2, more | The list is full: 6 items were not added | Listen er fuld: 6 ting blev ikke tilføjet | The same | M2-386 |
| 3, one | Groceries is full: 1 item was not added | Indkøb er fuld: 1 ting blev ikke tilføjet | The same on Lists, with the list's name, in place of "Groceries is full", which stays for an Undo refused at the tap | M2-386 |
| 3, more | Groceries is full: 6 items were not added | Indkøb er fuld: 6 ting blev ikke tilføjet | The same | M2-386 |

TalkBack reads each one when it appears. "This list is full" stays where the phone knows it at the tap: on the add sheet and for Undo and Redo, also the Undo in the message about a removal. Texts 2 and 3 are for what the server refuses afterwards, an item that an Undo or Redo made offline was to bring back too.

**Privacy text** (`docs/privacy`, M2-387). M2-387 put these words into those files.

**P1. When an account id goes from items** (section 7, "Items you added to other people's lists …"). In place of "the app then removes it":

* English: the app then starts to remove it. On a long list that can take some minutes; if the app is closed before it is done, it goes on when someone who can see the list next opens it.
* Danish, in place of "så fjerner appen det": så begynder appen at fjerne det. På en lang liste kan det tage nogle minutter; lukkes appen, før den er færdig, fortsætter den, næste gang en, der kan se listen, åbner den.

**P2. What a deleted household keeps** (section 7, "A deleted household is kept …"). The whole point becomes:

* English: A deleted household is kept as a record without its name and its members. It still holds the random account id of its last owner (it is needed to clean the household up), when the household was made and, if it had invites, what section 2 says is kept about them. Other ids of people who are no longer members are removed from it when the household is deleted, and the app starts to remove them from items on lists when someone who can see the list next opens it. Your own name and email address are not kept with these ids.
* Danish: En slettet husstand gemmes som en post uden navn og medlemmer. Den indeholder stadig det tilfældige konto-id for den sidste ejer (det skal bruges til at rydde husstanden op), hvornår husstanden blev oprettet, og, hvis den har haft invitationer, det, som afsnit 2 siger gemmes om dem. Andre id'er for folk, der ikke længere er medlemmer, fjernes fra den, når husstanden slettes, og appen begynder at fjerne dem fra tingene på listerne, når en, der kan se listen, næste gang åbner den. Dit eget navn og din e-mailadresse gemmes ikke sammen med disse id'er.

**P3. The same for the history of a list** (section 7; in the words on the history of a list, which M3-O10 approved in comment 8114953439 on issue 1704). In place of "Otherwise it is removed at the latest when … it stays":

* English: Otherwise the app starts to remove it at the latest when someone who can see the list next opens it, and on a long list that can take some minutes. On a list that nobody opens, it stays.
* Danish, in place of "Ellers fjernes det senest, når … bliver det stående": Ellers begynder appen at fjerne det, senest når en, der kan se listen, næste gang åbner den, og på en lang liste kan det tage nogle minutter. På en liste, ingen åbner, bliver det stående.

**P4. Who can read an invite** (section 3, a new point after "Your household"):

* English: **Someone who has an invite link** to your household and is signed in to Tally can read the household's name, the random account id of the member who made the invite, and when it was made and expires, without joining. That ends when the invite is used, revoked or cleaned up after it has expired. The app shows them only the household's name.
* Danish: **En, der har et invitationslink** til din husstand og er logget ind i Tally, kan læse husstandens navn, det tilfældige konto-id for det medlem, der lavede invitationen, og hvornår den blev lavet og udløber, uden at blive medlem. Det gælder, indtil invitationen er brugt, trukket tilbage eller ryddet op, efter at den er udløbet. Appen viser dem kun husstandens navn.

**P5. What is kept about invites** (section 2, a new point after "your household"):

* English: about your household's invites, so that nobody can make too many: how many were made in the latest period of 24 hours, when that period began, and a fingerprint of the latest invite's code (a number worked out from the code, which cannot be turned back into it). This stays when the invites themselves are gone;
* Danish: om husstandens invitationer, så ingen kan lave for mange: hvor mange der blev lavet i den seneste periode på 24 timer, hvornår perioden begyndte, og et fingeraftryk af den seneste invitations kode (et tal, der er regnet ud fra koden og ikke kan regnes tilbage til den). Det bliver liggende, når selve invitationerne er væk;

**P6. What stays on the phone** (section 2, "On your phone", after the sentence on the Missing or Have filter):

* English: It also remembers how you sort the Lists screen and which type of list it shows. These two choices are not tied to your account, so they stay on the phone when you sign out or delete your account; they go when the app is uninstalled.
* Danish: Den husker også, hvordan du sorterer skærmen Lister, og hvilken type lister den viser. De to valg er ikke knyttet til din konto, så de bliver på telefonen, når du logger ud eller sletter din konto; de forsvinder, når appen afinstalleres.

**P7. The export file** (section 2, "Export"). In place of "the file holds list names, … and years":

* English: the file holds list names, list types and each item's name, "I have it" and years; the JSON file also says whether a list is shared.
* Danish, in place of "filen indeholder listernes navne … og årstal": filen indeholder listernes navne og typer og hver tings navn, "Jeg har den" og årstal; i JSON-filen står der også, om en liste er delt.

## 9. Story coverage

Every v1 story appears in at least one diagram above. Each row lists every story id its section cites.

| Section | Stories |
|---|---|
| 1. Screen map | AUTH-01, AUTH-02, AUTH-03, AUTH-04, AUTH-05, AUTH-06, AUTH-07, AUTH-08, AUTH-09, AUTH-10, AUTH-11, AUTH-12, START-01, HH-01, HH-02, HH-03, HH-04, HH-05, HH-06, LIST-01, LIST-06, ITEM-05, VIS-03; M4: TRIP-01 |
| 2. Sign-in and account | AUTH-01, AUTH-02, AUTH-03, AUTH-04, AUTH-05, AUTH-06, AUTH-07, AUTH-08, AUTH-09, AUTH-10, AUTH-11, AUTH-12, HH-03, HH-06, LIST-01, VIS-01, SYNC-03; M3: AUTH-04.5 |
| 3. Household | AUTH-01, AUTH-05, AUTH-06, HH-01, HH-02, HH-03, HH-04, HH-05, HH-06, VIS-02, SYNC-03 |
| 4. Lists and sharing | LIST-01, LIST-02, LIST-03, LIST-04, LIST-05, LIST-06, VIS-01, VIS-02, VIS-03, VIS-04, SYNC-03; M3: LIST-08; M4: LIST-07, PACK-01, TRIP-01 |
| 5. Items | ITEM-01, ITEM-02, ITEM-03, ITEM-04, ITEM-05, ITEM-08; M3: ITEM-06, ITEM-07, LIST-08, SYNC-02, SYNC-04; M4: PACK-01, TRIP-01, TRIP-02 |
| 6. Offline and sync | ITEM-08, SYNC-01, SYNC-02, SYNC-03; M3: ITEM-06, SYNC-04; M4: TRIP-01 |
| 7. Language | LANG-01, LANG-02 |
| 8. Empty and error states | AUTH-01, AUTH-02, AUTH-05, AUTH-06, AUTH-07, AUTH-08, AUTH-09, AUTH-10, HH-01, HH-02, HH-03, HH-06, LIST-01, LIST-02, LIST-03, LIST-04, ITEM-01, ITEM-02, ITEM-05, SYNC-01, SYNC-02, SYNC-03, LANG-01; M3: ITEM-06, ITEM-07, LIST-08, SYNC-04; M4: PACK-01, TRIP-01, TRIP-02 |

The questions that blocked M0.5-03 (OQ-8, OQ-9, OQ-10, OQ-14, OQ-20) are decided and drawn in sections 1 and 4 to 6.

## 10. New open questions

Found while drawing the flow; all three decided by the owner on 2026-11-16 (issue #15). Ids continue the numbering of
[stories section 11](stories.md#11-open-questions).

| Id | Question | Decision (owner, 2026-11-16) | Stories |
|---|---|---|---|
| OQ-20 | A user who is not in a household taps "Share with household": does the app show a household step (create one with a name, or join with a link) and then share, or create a household for them behind the scenes (OQ-1 leaves this to M1/M2)? | **Decided, differs from the recommendation:** in v1 "Share with household" is disabled with a message; the household step comes after v1. | VIS-02, HH-01 |
| OQ-21 | An invite link opened on a phone without the app: open the Play Store page and ask the person to open the link again after installing? (Firebase Dynamic Links is shut down and there are no Cloud Functions, so the link may not survive the install.) | **Decided:** yes, a simple web page; its hosting and subdomain are an open owner item. | HH-02, HH-03 |
| OQ-22 | Besides first sign-in, joining and creating an invite (SYNC-03): do opening an invite link, leaving, removing a member, transferring ownership, deleting the household, sharing, stopping sharing and deleting the account also need a connection, or may some wait offline and be sent later? | **Decided:** household, invite and sharing actions need a connection ("This needs a connection"); list and item changes work offline. **Amended (owner decision 8087044782 on #1589):** deleting a shared list needs a connection too; a private list can still be deleted offline. | SYNC-03, HH-03, HH-05, HH-06, VIS-02, VIS-04, AUTH-04, LIST-04 |

Deleting the account and turning two-step verification on or off are not named in the OQ-22 answer; they need a
connection anyway, because the server demands a recent sign-in first (AUTH-04, AUTH-09, SYNC-03).
