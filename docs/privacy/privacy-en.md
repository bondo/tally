# Privacy in Tally

> Approved by the owner (task MO-O2, OQ-30; changes to sections 2, 3, 5 and 7 approved 2026-12-22, to section
> 5 again 2026-12-23 and to section 2 again 2026-12-24, the words on archived lists in it (the stored ids and
> the export; task MO-O35) approved 2026-12-24, the words on My order in it (task M2-O5) approved 2026-12-25,
> the words in it on the note that you were signed out (task MO-O37) approved 2026-12-27, the words on the
> history of a list in sections 2, 3 and 7 (task M3-O10) approved 2026-12-27, the changes of task M2-O8 to
> sections 2, 3 and 7 approved 2026-12-27, comment 8114890318 on issue 1704, and the words in section 2 on a
> refused change in the record the phone keeps (task MO-O36) approved 2026-12-27, comment 8133226336 on issue
> 1704), except section 10, a draft awaiting approval (task MO-04).
> Not legal advice, and not a claim that the app meets any law. Text in
> `[To confirm ...]` is still to be confirmed. The Danish text is
> `privacy-da.md`; both have the same sections.

## 1. Who is responsible

Tally is a small app for shared household lists, made by Bjarke Andersen. That person decides
what data the app collects and is responsible for it. Questions go to the contact in section 9.

## 2. What Tally stores about you

**Your account** (Firebase Authentication, run by Google):

- your email address;
- your password, if you sign up with email and password (only Google stores it; Tally's own database never holds
  it);
- if you sign in with Google: your Google account's identifier and the profile data Google shares at sign-in: your
  name, your email address and a link to your profile photo. The app does not show or use the photo.
  `[To confirm (MO-O5) with a real Google sign-in: on the Firebase Auth emulator (M1-67) the sign-in record keeps all
  of these and, for every sign-in method, also when the account was created, when you last signed in and when your
  sign-in was last renewed; MO-O2 decides whether this text names those times.]`
- if you turn on two-step verification: what is needed to check your authenticator app's codes;
- technical data that Google logs when you sign in, such as your IP address and the type of device or browser.

**Your data in the app** (Cloud Firestore, run by Google):

- the name you choose for yourself ("Your name"). Your household sees this name, never your email address;
- your household: its name, its members' names and roles, and invite links (each holds the household's name) until
  they are used or revoked, or cleaned up after they expire (an invite expires after 7 days);
- about your household's invites, so that nobody can make too many: how many were made in the latest period of 24 hours, when that period began, and a fingerprint of the latest invite's code (a number worked out from the code, which cannot be turned back into it). This stays when the invites themselves are gone;
- about your place in the household: when you joined and, if you joined with an invite, that invite's code;
- if you are removed from a household: a short note with your random account id and the time, kept until the
  owner's app has finished removing you;
- on your household, its invites and your lists: your random account id (who made them, and who owns the household)
  and when each was created (for lists, also when last changed);
- your lists and their items: names, "I have it", the years on collection lists, and when an item was added or last changed (and, by a random account id
  that is not your name, who; section 7 says when it is removed);
- if you or someone else arranges a list by hand ("My order"): the order, as the random ids of its items, also of items
  removed since, and when My order was first chosen. It does not say who chose it or who moved what. Everyone who can
  see the list can read it, and it is deleted with the list. If an older version of the app deletes the list, the order
  can stay behind; no user can read it then;
- the history of each list, private lists too: each time you or someone else adds, renames, changes the years of,
  checks, unchecks or removes an item, or renames the list, Tally stores the change in a log. It holds what was done,
  the item's name, what was there before and after (so old names and removed items), when it was done, whether it was an
  Undo or Redo, for a removed item whether the person who removed it had added it, and the time of the newest change on
  the list that the phone had seen. Each person has their own log on a list. It holds the account id of who made the
  changes, not their name, and when it was started. The history stays until the list is deleted. A deleted list is
  hidden at once, but a long history takes days to delete, as Tally is opened; if someone else deletes a list that was
  shared, the history from before the share stays until the person who made the list opens Tally. In the app you cannot
  turn it off or delete a single line of it. It is used for Undo and Redo and for the log of changes (section 3 says who
  can see it, section 7 what happens when someone goes). Changes made before the app kept a history are not in it, and
  changes made in an older version of Tally can be missing;
- which lists you pinned or archived: the random ids of those lists. No other user can read them, and they are deleted
  with your account. The id of a list that is deleted, or that you can no longer see, can stay there until then.

**Export:** in Account you can choose **Export lists** to save your lists as a JSON or CSV file in a place you pick
on your phone. The app reads all lists you can see, archived ones too, and their items once to make the file (it
needs a connection); the file holds list names, list types and each item's name, "I have it" and years; the JSON file also says
whether a list is shared. It leaves the history out. It holds no account ids and no email addresses. Tally does not keep a copy and sends the file
nowhere; what you do with it is up to you.

**On your phone:** a copy of your lists, and of the parts of their history that the app has read, so the app also works
offline, and the name of your household. All of these are
removed when you sign out or delete your account. The phone also keeps when you last opened each list on it, to
sort your lists; this never leaves the phone and is removed too when you sign out (signing out clears all of
Tally's data on the phone for your account). This also happens when Firebase signs you out by itself, which it does
when it next renews your sign-in on this phone (within about an hour while Tally is open and online) after the account
was deleted or its password changed elsewhere.
The phone also remembers the Missing or Have filter chosen on each list; it is removed in the same way.
It also remembers how you sort the Lists screen and which type of list it shows. These two choices are not tied to your account, so they stay on the phone when you sign out or delete your account; they go when the app is uninstalled.
So that the app can tell you if a change could not be saved, also after a restart, the phone keeps a short record of the
changes to your items, your new lists and new list names that are not yet settled: a random id for the change, the random
ids of the list and the item, and what the change should lead to (that the list or item is there, or that the item is
removed, whether "I have it" is set and, for a new name or new years, when it was last changed before that, if the app
knows it). The record holds no names, years or account ids, and the app does not send it anywhere. It keeps only the
latest change of each list or item, until the app has finished with it: usually when it has been saved, is no longer
wanted or you have been told it could not be saved. One exception: if a change was refused while the app was running
and the app is to tell you so, it is marked as refused and stays, also beside a later change of the same list or item,
until that message has been shown to you or you delete the list. The whole record is removed in the same way
as the other data when you sign out.

So that the sign-in screen can tell you that you were signed out, the phone also keeps one short note: that someone is
signed in, or that they were signed out without having signed out themselves or deleted the account on this phone, and
whether some of their changes had not yet been confirmed as saved, so may be lost. The note holds nothing about the
account or the lists, and the app does not send it anywhere. Signing out or deleting your account on this phone
removes it; if you are signed out in any other way, it stays until someone signs in on this phone.

Tally has no ads and **no usage analytics**: the app does not collect statistics about what you do in it. If you turn
crash reports on, Google is also told when you use the app (section 5).

## 3. Who sees your data

- **You** see your own lists. A list is private until you share it with your household.
- **Your household** sees the lists you share with it, your name and whether you are the owner. It never sees your
  email address. Members of your household can also read when you joined, the code of the invite you used and your
  random account id; the app does not show these.
- **Someone who has an invite link** to your household and is signed in to Tally can read the household's name, the random account id of the member who made the invite, and when it was made and expires, without joining. That ends when the invite is used, revoked or cleaned up after it has expired. The app shows them only the household's name.
- **The history of a shared list:** every member of your household, also one who joins later, can read who changed what
  since the list was last shared: what someone added, renamed (with the old name), checked, unchecked and removed, which
  years they changed, what they renamed the list to and from, whether they did it with Undo or Redo, and so also when
  they did it. The app shows this to them in the list's log of changes, with the person's name, the date and the time.
  It also shows a name when your change and another person's change to the same thing collide. What other people did
  before the list was last shared, only the person who made the list can read, back to when the list was made. Members
  can also read when each person's log was started and closed, also before the share, and the account id in it until it
  is removed, and each change has a running number, which shows about how many that person had made on the list before;
  the app does not show these. While a list is not shared, only the person who made it can see it; others can then read
  no more than their own changes, and only until their account id is removed from them.
- **Google** runs the services above on behalf of Tally (as a "processor"): it stores and processes email
  addresses, passwords and list data so the app can work. The app sends your data to no other service.
- **GitHub Pages**, the web host of `tally.bjarkebjarke.dk`: invite links, the deletion page and this privacy text
  (section 7 describes deletion) are web pages there. When you open one in a browser, the host sees the page address (for an invite, that
  includes the invite code) and your IP address.
- **The person responsible** (section 1): if you write to the contact (section 9) or ask for deletion without the
  app (section 7), they receive your email address and what you write.

## 4. Where your data is

- **Sign-in (Firebase Authentication)** is processed **in the USA**: Google runs this service only from data
  centres there.
- **Your lists and household (Cloud Firestore)** are stored **in the EU**, in Google's `eur3` location
  (Belgium and the Netherlands). Google may process the data outside the EU under its own terms.

## 5. Crash reports (only if you turn them on)

Crash reports are **off** until you turn on "Send crash reports" in Account. You can turn them off again at any time.
They are also turned off when you are signed out of the app, for example when you sign out or delete your account, so
each person who signs in on this phone decides for themselves.

When they are on and the app crashes or stops responding, a report goes to Google's Firebase Crashlytics. It holds, for example, what
went wrong in the app's code (the crash trace), the app version, the phone model and Android version, technical
details such as free memory and disk space and whether the phone is rooted, and random identifiers for the app
installation so that crashes from the same phone can be grouped. The app never sets a user id or custom keys in
the report, so it holds no name, email address or list contents. Google keeps crash reports for 90 days.

While crash reports are on, Google also gets a short message when nothing has gone wrong: when you start the app,
or come back to it after more than 30 minutes away. It holds details about the phone and its software (maker, model,
Android version and system build), the app's name and version, the phone's language, region and time zone settings,
the kind of network connection and your mobile operator's code from the SIM card, random identifiers for the app
installation and the session, a session number, the time and some technical details about how the app is running.
Crash reports are sent the same way, so they can carry these details about the phone too. Google uses the messages
for figures about how stable the app is. They hold nothing about what you do in the app.

While crash reports are off, no new reports or messages are sent. One that was already waiting on the phone for a
connection when you turned them off may still be sent.

## 6. Checking the device (App Check)

To protect your data against scripts and tampered devices, the app checks with Google's **Play Integrity** that it
runs on a genuine Android device. It does not check the app itself. On each check, the app sends signals about the
device's integrity to Google, and Google answers with a token, valid for a limited time, that the app shows to
Firebase. Tally uses the result only for this check.

## 7. Deleting your account

**In the app:** open **Account** and choose **Delete account**. You may be asked to sign in again first.

- Your account, your name and every list you created (private and shared, with all their items) are deleted.
  Members of your household lose the lists you shared with them.
- If you are the owner of a household with other members, the app first asks you to hand over ownership. Nothing is
  deleted before that.
- If you are the last member, the household is deleted too.
- The history of the lists you created is deleted with them. A long history takes days to delete, because of the limits
  of the service that stores it. Meanwhile the lists are hidden from everyone. The deletion only goes on when you open
  Tally again on the same phone on a later day (after signing out, after a reinstall or on another phone you must choose
  **Delete account** again); until it is finished, the rest of the history and your account are still stored. On the
  last day you sign in once more, and then your account is deleted.
- What you did on other people's lists **stays in their history, without your name, also after you delete your
  account**, until the list is deleted. The same happens when you leave the household, are removed, or a list stops
  being shared with you. Your name is gone from the log at once. When you delete your account in the app, the app
  removes your random account id from the logs on the lists you can still see. Otherwise the app starts to remove it at the
  latest when someone who can see the list next opens it, and on a long list that can take some minutes. On a list
  that nobody opens, it stays. If you join again, or the
  list is shared with you again, before that has happened, it stays until you open the list yourself, or until you are
  gone again and someone else opens it. Your earlier changes do not get your name back.
- Without names, the changes of one former person are still tied to each other under a random number, and what is stored
  also says when the account id was taken out; the app shows neither. When only one person has gone, the others know
  whose changes they were.
- Items you added to other people's lists stay in those lists, and your random account id is removed from them.
  If you had already left the household, were removed or the list stopped being shared with you, your random account
  id may stay on such an item until someone who can see the list next opens it; the app then starts to remove it. On a long
  list that can take some minutes; if the app is closed before it is done, it goes on when someone who can see the list
  next opens it. Items do not hold your name or email address.
- A deleted household is kept as a record without its name and its members. It still holds the random account id of its last owner (it is needed to clean the household up), when the household was made and, if it had invites, what section 2 says is kept about them. Other ids of people who are no longer members are removed from it when the household is deleted, and the app starts to remove them from items on lists when someone who can see the list next opens it. Your own name and email address are not kept with these ids.
- When a household is deleted, its invites are deleted too. If that is interrupted, the app finishes it the next
  time the person who was its owner opens the app.

**Without the app:** you can also ask for your account to be deleted on a web page at
`tally.bjarkebjarke.dk/delete-account/`.

Google deletes the remaining sign-in data on its side within 180 days and logged IP addresses after a few weeks.

## 8. Changes

This text may change. The current version is the one on this page.

## 9. Your rights and contact

*Not legal advice.* You can ask the person responsible for:

- **access**: to see what Tally holds about you;
- **correction**: to fix what is wrong (your name you can change yourself in Account);
- **deletion**: in the app or without it (section 7);
- and you can **complain** to the Danish data protection authority, Datatilsynet.

Why Tally handles your data: to provide the app you asked for (a contract), and, for crash reports, your consent
(the switch in Account, section 5).

Questions about your data or this text: `tally@bjarkebjarke.dk`.

## 10. If you are 13 to 17

`[To approve (MO-04, owner decision 7486787483): this section is a draft for the owner to approve, like the rest of
this text (MO-O2).]`

Tally is meant for people aged **13 and older** who live in the EU or the EEA (the target age in Google Play is 13+).
This text makes no statement about the rules of other countries. If you are under 13, you are asked not to use the app.
Tally does not check anyone's age, so it relies on you to follow this.

- **What Tally collects: the same as for everyone.** Tally collects the same data from every user and handles it the
  same way (sections 2 to 6). There is no separate collection, profile or setting for users under 18, and no ads or
  usage analytics for anyone.
- **Crash reports.** They are off until you turn them on (the switch in Account, section 5). In Denmark you can consent
  to online services yourself from 13; in some other EU countries the age is higher, 14, 15 or 16. To keep it simple, if you are under 16, turn crash reports on only with a parent's
  or guardian's OK. Tally does not check that OK; it relies on you.
- **A parent or guardian can ask for deletion.** You can delete your account yourself in the app (section 7). A parent
  or guardian can also write to `tally@bjarkebjarke.dk` (section 9) and ask for the account and its data to be
  deleted; they can also ask to use the rights in section 9 (access, correction, deletion, complaint) on your behalf. Before acting,
  the person responsible asks for a way to check that the request comes from the parent or guardian of the account
  holder, and tells the account holder by email about the request.
  `[To confirm (MO-04): what exactly the check is, and what the account holder is told; whether the consent age covers crash reports, and
  whether the contract basis holds for users under 18.]`

_Sections 1 to 9 approved 2026-12-06; changes to sections 2, 3, 5 and 7 approved 2026-12-22, to section 5 again 2026-12-23 and to section 2 again 2026-12-24; the words on archived lists in section 2 (the stored ids and the export; task MO-O35) approved 2026-12-24. The words on My order in section 2 (task M2-O5) approved 2026-12-25. The words in section 2 on the note that you were signed out (task MO-O37) approved 2026-12-27. The words on the history of a list in sections 2, 3 and 7 (task M3-O10) approved 2026-12-27. The changes of task M2-O8 to sections 2, 3 and 7 approved 2026-12-27 (comment 8114890318 on #1704). The words in section 2 on a refused change in the record the phone keeps (task MO-O36) approved 2026-12-27 (comment 8133226336 on #1704). Section 10 awaits approval._
