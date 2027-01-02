package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Add
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Edit
import dk.bjarkebjarke.tally.domain.list.HistoryChange.Remove
import dk.bjarkebjarke.tally.domain.list.HistoryChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.concurrent.shouldCompleteWithin
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.util.concurrent.TimeUnit
import kotlin.random.Random

// trace: M3-11.1.3.1 SYNC-04.1 SYNC-04.2 SYNC-04.3 SYNC-04.4 SYNC-04.5 SYNC-04.6
// trace: M3-29 SYNC-04.1 SYNC-04.3 SYNC-04.6
// trace: M3-11.1.3.1.2 SYNC-04.1

private const val ME = "me"
private const val ANNA = "anna"
private const val MILK = "Milk"

/** Each a name, and under it a [TapCase]: its history => what Undo all shows | where Redo all ends. */
private const val CASES = """
H5: two offline renames, both undone, the first from before hers: undoing all ends on my first name
  1 Milk>Oat; Anna Oat>Soy; 2 Oat>Mine; 2 Mine>Oat U4; 2 Oat>Milk U2 => Soy, Milk | Mine
H5: the same over her name, and I undo mine too
  Anna Milk>Oat; 1 Milk>Rye; 1 Milk>Mine; 1 Rye>Milk U3; 1 Mine>Milk U4 => Oat, Milk | Mine
H5: the same with my year: undoing all takes that off
  1 Milk>Mine/1980; Anna Mine/1980>Soy/1985; 2 Mine/1980>Mine; 2 Mine>Mine/1980 U4; 2 Mine/1980>Milk U2 => Soy, Soy/1985, Soy | Mine
H5: my other phone's unseen name that it has undone since does not come back
  1 Milk>Oat; 1 Milk>Mine; 1 Oat>Milk U2 => Milk | Oat
H5: the same with a year, in an item that I added: that is taken back too
  1 ->Milk; 2 Milk>Mine/1970; 2 Milk>Rye/1980; 2 Mine/1970>Milk U3 => - | Mine/1970
H5: my other phone's Undo put her year back before I undo mine: undoing all takes that off
  Anna Milk>Milk/1979; 1 Milk>Oat/1985; 2 Milk/1979>Soy/1985; 2 Soy/1985>Milk/1979 U4 => Oat/1979, Milk, Milk/1979, Milk | Soy/1985
H5: the same with her name too, and both my phones wrote the same year
  Anna Milk>Rice/1970; 1 Milk>Mine/1980; 2 Rice/1970>Rye/1980; 2 Rye/1980>Rice/1970 U4 => Mine/1970, Rice/1970, Milk | Rye/1980
H5: both my phones wrote the same year and one undid its own: once Redo puts it on, Undo takes it off
  1 Milk>Rye/1980; 1 Milk>Mine/1980; 1 Mine/1980>Milk U3 => Rye, Milk | Mine/1980
H5: both my phones undo their own rename, the older one first: Redo all ends on my newest
  1 Milk>Rye; 1 Milk>Mine; 2 Rye>Milk U2; 1 Mine>Milk U3 => Milk | Mine
H5: the same with a year on the newest: undoing all takes that off too
  1 Milk>Rye; 1 Milk>Mine/1970; 1 Rye>Milk U2; 1 Mine/1970>Milk U3 => Milk | Mine/1970
H5: the same, the newest one first and over her name
  Anna Milk>Oat; 1 Milk>Mine; 1 Milk>Rye/1970; 1 Rye/1970>Milk U4; 1 Mine>Milk U3 => Oat, Milk | Rye/1970
H5: my other phone undid the same name, then I put mine on again: Undo takes it off
  1 Milk>Mine/1980; 1 Milk>Mine; 1 Mine/1980>Milk U2; 1 Mine>Milk U3; 1 Milk>Mine R3 => Milk | Mine/1980
H5: both my phones wrote the same name, one undid and redid its own offline: one Undo takes it off
  1 Milk>Oat; 1 Milk>Oat; 1 Oat>Milk U3; 1 Milk>Oat R3 => Milk | Oat
H5: both my phones change what I added, and I undo one change and the add: undoing all takes it off again
  1 ->Milk; 2 Milk>Mine/1970; 2 Milk>Rye; 2 Rye>Milk U4; 2 Milk>- U2 => - | Rye
H5: the same, both changes are undone and not the add: the older name does not come back
  1 ->Milk; 2 Milk>Rye/1970; 2 Milk>Mine; 2 Rye/1970>Milk U3; 2 Mine>Milk U4 => - | Mine/1970
H5: my other phone ticks what I added, and I remove it unseen: undoing all takes the add back each time
  1 ->Milk; 2 Milk>Milk+; 2 Milk>- => Milk+, Milk, - | -
H5: under a step of my other phone is what is left of an older one, in two steps, over her name and year
  Anna Milk>Rice/1979; 1 Milk>Rye/1980; 1 Rye/1980>Mine; 2 Rice/1979>Mine/1970 => Mine, Rye/1980, Rice/1979, Milk | Mine/1970
H5: Redo all ends, when one of my phones undid, redid and undid what it had taken off
  Anna Milk>Soy/1979; 1 Milk>Milk/1980; 1 Milk>Tea/1970; 1 Milk/1980>Milk; 1 Milk>Milk/1980 U5; 1 Milk/1980>Milk U3 => Tea/1970, Soy, Milk, Milk/1979, Milk | Tea
H5: my other phone removes the item and undoes that, I edit it and undo that: her version stays
  Anna Milk>Oat/1985; 1 Milk>-; 1 ->Milk U3; 2 Oat/1985>Oat; 2 Oat>Oat/1985 U5 => Oat/1985 | Milk
H5: the same, and she had put the old name back: an early Undo of the removal did not show that
  Anna Milk>Oat/1985; Anna Oat/1985>Milk/1985; 1 Milk>-; 1 ->Milk U4; 2 Oat/1985>Milk; 2 Milk>Oat/1985 U6 => Milk/1985 | Milk
H5: both my phones remove the item, she had put the old name back: her last version is shown
  Anna Milk>Oat; Anna Oat>Milk/1985; 1 Milk>-; 1 ->Milk U4; 1 Milk>-; 2 ->Oat U6 Other => Milk/1985 | -
H5: the same with one phone, an early Undo of the removal and of a rename
  1 Milk>Oat; Anna Oat>Soy; Anna Soy>Oat/1979; 2 Oat>-; 2 ->Oat U5; 2 Oat>Milk U2 => Oat/1979 | -
H5: I edit it, my other phone removes it twice: her name is still shown
  Anna Milk>Soy/1985; 1 Milk>Rye; 1 Milk>-; 1 ->Milk U4; 1 Rye>Milk U3; 1 Milk>Rye R3; 1 Rye>Milk U3; 1 Milk>- R4 => Milk/1985, Soy/1985, Milk/1985 | -
H5: she put the old name back before my other phone's removal: after a Redo, Undo takes mine off again
  1 Milk>Rye/1979; Anna Rye/1979>Milk/1979; 1 Milk>-; 1 ->Milk U4; 2 Rye/1979>Milk U2 => Milk | -
H5: my other phone's edit was made on what a Redo of mine wrote: the next Redo leaves it above that
  1 Milk>Rye; 1 Rye>Milk U2; 1 Milk>Rye R2; 1 Milk>Mine/1980; 1 Rye>Milk U2; 1 Milk>Rye R2 => Rye, Milk | Rye/1980
H5: one phone, offline: I undo a rename and the one below it, which an older Undo had put back: that does not stay
  1 Milk>Mine; 2 Mine>Rye; 3 Rye>Mine U3; Anna Mine>Oat; 4 Mine>Tea; 4 Tea>Mine U6; 4 Mine>Milk U2 => Oat, Milk | Tea
H5: my other phone renames twice what I added and undoes the second, I remove it unseen: the add goes each time
  1 ->Milk; 2 Milk>Tea; 2 Tea>Rye/1980; 4 Rye/1980>Tea U4; 2 Milk>- => Tea, Milk, - | -
H5: the same, its Undo puts a year back that it had taken off
  1 ->Milk; 2 Milk>Tea/1980; 2 Tea/1980>Tea; 2 Tea>Tea/1980 U4; 2 Milk>- => Tea/1980, Milk, - | -
H2: two phones show my older name at the same time: that counts once
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Rye U3 Other; 3 Mine>Rye U3 Other => Milk | Mine
H5: an Undo of my other phone had put my undone year back before I renamed it: Undo shows that, then the old value
  1 Milk>Milk/1980; 2 Milk/1980>Rye; 2 Milk/1980>Milk U2; 3 Rye>Milk/1980 U3; Anna Milk/1980>Oat/1980; 5 Milk/1980>Mine => Oat, Milk/1980, Milk | Mine
H4: she wrote the year that I had undone, and my Undo had shown it: my removal gives it back
  1 Milk>Milk/1980; Anna Milk/1980>Milk; Anna Milk>Milk/1980; 1 Milk/1980>Milk U2; 5 Milk>Milk/1980 U5 Other; 6 Milk/1980>Rye; 6 Rye>Milk/1980 U7; 7 Rye>- => Milk/1980 | -
H5: the same with an edit over her new name
  1 Milk>Milk/1980; Anna Milk/1980>Milk; Anna Milk>Milk/1980; 1 Milk/1980>Milk U2; 5 Milk>Milk/1980 U5 Other; Anna Milk/1980>Oat/1980; 6 Milk/1980>Rye/1990 => Oat/1990, Milk/1980 | Rye/1990
H5: the same Undo of my other phone, but mine was made without having seen it: that name does not come back
  1 Milk>Rye; 2 Rye>Mine; 2 Rye>Milk U2; 3 Mine>Rye U3; 4 Milk>Tea => Milk | Tea
H5: my undone year was put back after I had undone and redone the add: Undo shows that, then the old value
  1 ->Milk; 2 Milk>Milk/1980; 3 Milk/1980>Rye; 3 Milk/1980>Milk U3; 5 Rye>- U2; 6 ->Rye R2; 4 Rye>Milk/1980 U4; Anna Milk/1980>Oat/1980; 8 Milk/1980>Mine => Oat, Milk/1980, Milk, Milk | Mine
H5: my other phone put a name back after my Redo of the add, and mine had seen it: the value from before both is that one
  1 ->Milk; 2 Milk>Rye; 3 Rye>Milk; 1 Milk>- U2; 5 ->Milk R2; 3 Milk>Rye U4; Anna Rye>Oat; 7 Rye>Tea => Oat, Rye, Rye, Rye | Tea
H5: a name that I had undone and that was not on the list when I made my change does not come back
  1 Milk>Rye; 2 Rye>Tea; 3 Tea>Cola; 2 Rye>Milk U2; 3 Cola>Tea U4; Anna Tea>Oat; 6 Tea>Mine; 6 Tea>Rye U3 => Oat, Milk | Tea
H5: the same, but it was on the list when I made the change that my other phone undoes: it stays
  1 Milk>Rye; 2 Rye>Tea; 2 Rye>Milk U2; 3 Tea>Rye U3; 5 Rye>Cola; Anna Cola>Oat; 6 Cola>Mine; 6 Cola>Rye U6 => Oat, Rye | Cola
H5: the same, but my phone had not seen that it was put back: it does not come back
  1 Milk>Rye; 2 Rye>Tea; Anna Tea>Oat; 1 Rye>Milk U2; 2 Tea>Rye U3; 6 Rye>Cola; 1 Milk>Mine; 6 Cola>Rye U7 => Milk, Oat, Milk | Cola
H2: her year was on the list when I made my change, then my other phone repeats the Undo that mine had seen: it stays
  1 Milk>Milk/1980; Anna Milk/1980>Milk; Anna Milk>Milk/1980; 1 Milk/1980>Milk U2; 5 Milk>Milk/1980 U5 Other; Anna Milk/1980>Oat/1980; 6 Milk/1980>Rye; 2 Milk/1980>Milk U2 => Oat, Milk/1980 | Rye
H5: each of my phones undid its own rename, then one renames it again unseen: undoing all ends on the first name
  1 Milk>Rye; 2 Rye>Milk/1979; 1 Rye>Milk U2; 2 Milk/1979>Rye U3; 5 Rye>Milk; 2 Rye>Mine; 5 Milk>Rye U6 => Milk | Milk
H5: the same with a year, a Redo and one more rename: undoing all does not stop at the name that was put back
  1 Milk>Rye/1979; 2 Rye/1979>Milk/1979; 1 Rye/1979>Milk U2; 2 Milk/1979>Rye/1979 U3; 5 Rye>Milk R3; 5 Rye>Mine; 5 Mine>Rye U7; 5 Milk>Rye U3; 9 Rye>Mine => Rye, Milk | Mine
H5: below a rename that I undo later is one that I had put on again: that one comes back, not the undone one above it
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 4 Tea>Cola; 1 Mine>Milk U3; 6 Milk>Cola R3; 5 Cola>Tea U5; Anna Tea>Oat; 8 Tea>Soy; 8 Tea>Mine U4 => Oat, Mine, Mine, Mine | Tea
H5: the same with one that I never undid, made offline: it stays, also when I put the add on again since
  1 ->Milk; 2 Milk>Rye; 2 Rye>Tea; 4 Tea>Cola; 1 Milk>- U2; 6 ->Milk R2; 5 Cola>Tea U5; Anna Tea>Oat; 8 Tea>Mine; 8 Tea>Rye U4 => Oat, Rye, Rye, Rye | Tea
H5: the same two renames, and my phone had seen that the upper one was undone: the lower one is what is left
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 4 Tea>Cola; 1 Mine>Milk U3; 6 Milk>Cola R3; 5 Cola>Tea U5; Anna Tea>Oat; 6 Tea>Mine U4; 9 Oat>Milk => Mine, Oat, Oat | Milk
H5: my phone had seen the Undo and the Redo of a name, then my other phone undoes it again: it does not come back
  1 Milk>Rye; 2 Rye>Milk U2; 3 Milk>Rye R2; Anna Rye>Oat; 4 Rye>Mine; 4 Rye>Milk U2 => Oat, Milk | Rye
H5: I rename twice without having seen a Redo that is undone again in between: that name does not come back
  1 Milk>Rye; 2 Rye>Mine; 2 Rye>Milk U2; 4 Milk>Rye R2; 4 Milk>Cola; 4 Rye>Milk U2; 4 Cola>Tea; 8 Tea>Cola => Tea, Milk | Cola
H5: a late Undo of a rename by a phone that had seen nothing: the name that I had undone before does not come back
  1 Milk>Rye; 2 Rye>Mine; 2 Rye>Milk U2; 3 Mine>Rye U3; 5 Rye>Mine; 1 Milk>Tea; 5 Mine>Cola; 1 Tea>Milk U7 => Mine, Rye, Milk, Mine, Milk | Cola
H5: two offline renames, both undone, one again after a Redo that my phone had not seen: nothing is left to undo
  1 Milk>Rye; 1 Milk>Mine; 2 Rye>Milk U2; 1 Mine>Milk U3; 5 Milk>Mine R3; 5 Milk>Rye; 5 Mine>Milk U3 Other => Milk | Rye
H5: below a rename that is undone, redone and undone again is one that stands: that one is what is left
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 4 Tea>Cola; 1 Mine>Milk U3; 6 Milk>Cola R3; 5 Cola>Tea U5; Anna Tea>Oat; 6 Tea>Mine U4; 9 Oat>Milk; 6 Mine>Tea R4; 9 Milk>Rye; 6 Tea>Mine U4 => Oat, Mine, Milk, Mine, Mine | Tea
H5: two late Undos in a row above a rename that I had put on again before: that one stands, not the undone one
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 4 Tea>Cola; 1 Mine>Milk U3; 6 Milk>Cola R3; 5 Cola>Tea U5; 6 Tea>Mine U4; 3 Mine>Rye; 7 Cola>Tea/1980; 11 Tea/1980>Mine/1980 U10 => Mine, Rye, Milk | Tea/1980
H5: I rename without having seen that my other phone shows my older name: Undo shows that one, then the one before
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Rye U3 Other; 3 Mine>Tea => Rye, Milk | Tea
H5: two offline renames, both undone and one redone, and I had not seen the last two: Undo shows the one that stands
  1 Milk>Mine/1980; 1 Milk>Mine; 1 Mine/1980>Milk U2; 1 Mine>Milk U3; 3 Milk>Mine R3; 4 Milk>Tea => Mine, Milk | Tea
H5: my rename, then a late Undo by a phone that had seen nothing: the name that was undone before mine does not come back
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 4 Tea>Cola; 1 Mine>Milk U3; 6 Milk>Cola R3; 5 Cola>Tea U5; 7 Cola>Oat; 1 Tea>Mine U4 => Rye, Milk | Tea
H4: my other phone had put her year back, and I write that year too without having seen it: undoing mine leaves hers
  1 Milk>Milk/1980; Anna Milk/1980>Milk; Anna Milk>Milk/1980; 1 Milk/1980>Milk U2; 5 Milk>Milk/1980 U5 Other; 5 Milk>Mine/1980 => Milk/1980 | Mine/1980
H5: my other phone puts a name back twice, without having seen that I had undone it: that name does not come back
  1 Milk>Rye; 2 Rye>Mine; 2 Rye>Milk U2; 3 Mine>Rye U3; 3 Rye>Milk; 3 Milk>Rye U6; 3 Milk>Tea => Milk | Tea
H5: a late Undo of a rename that was redone: below it is what its phone had seen when it made it, not when it redid it
  1 Milk>Rye; 2 Rye>Mine; 1 Rye>Milk U2; 2 Mine>Rye U3; 5 Rye>Mine R3; 6 Mine>Milk; 6 Milk>Mine U7; 7 Milk>Tea; 7 Mine>Rye U3 => Milk | Mine
H5: I rename a name that was back on the list under one that I had redone, then it is undone late: it does not come back
  1 Milk>Rye; 2 Rye>Mine; 3 Mine>Rye U3; 4 Rye>Tea; 4 Rye>Mine R3; 5 Tea>Rye U5; Anna Rye>Oat; 7 Rye>Cola; 5 Rye>Milk U2 => Oat, Milk | Rye
H5: an undone name was back on the list when I renamed it, then a step of it is redone late: from before both is that name
  Anna Milk>Oat; 1 Milk>Rye; 3 Rye>Tea; 3 Rye>Oat U3 Other; 5 Oat>Milk U3 Before; 4 Tea>Rye U4; Anna Rye>Soy; 7 Rye>Cola; 5 Milk>Oat R3 Before => Oat, Soy, Rye | Oat
H5: of five renames on two phones only the first two stand, the second after a Redo: no undone name is shown
  1 Milk>Rye; 1 Milk>Mine; 3 Mine>Tea; 4 Tea>Cola; 1 Mine>Milk U3; 6 Milk>Cola R3; 5 Cola>Tea U5; 6 Cola>Mine; 5 Tea>Mine U4; 6 Mine>Cola U9 => Rye, Milk | Tea
H5: two renames by a phone that had seen nothing, both undone, the second late: the first name does not come back
  1 Milk>Rye; 1 Rye>Tea; 3 Tea>Cola; 2 Rye>Milk U2; 3 Cola>Tea U4; Anna Tea>Oat; 6 Tea>Mine; 6 Tea>Rye U3 => Oat, Milk | Tea
H5: both my phones wrote the same name, one then wrote the old one back: undoing all ends on the old name
  1 Milk>Mine; 1 Milk>Mine/1970; 1 Mine/1970>Milk; 1 Mine>Rye => Milk, Mine/1970, Mine, Milk | Rye
H5: the same with a year: my other phone's edit took off the one that both had written
  1 Milk>Milk/1980; 1 Milk>Mine/1980; 1 Milk/1980>Rye; 1 Mine/1980>Rye => Mine, Mine/1980, Milk/1980, Milk | Rye
H5: my other phone wrote the old name back, then I undo my rename without having seen that: nothing is left to undo
  1 Milk>Rye; 2 Rye>Milk; 1 Rye>Milk U2 => Milk | Rye
H5: the same when it also wrote a year: Redo brings that back, and Undo takes it off, not the name that was undone
  1 Milk>Rye; 2 Rye>Milk/1980; 1 Rye>Milk U2 => Milk | Rye/1980
H5: my other phone put the name from before my second rename back: that is passed over after the next Undo too
  1 Milk>Rye; 1 Milk>Tea; 3 Tea>Milk; 1 Tea>Milk U3 => Rye, Milk | Milk
H5: my other phone renamed my name, then I undo mine unseen: its name is gone and mine does not come back
  1 Milk>Rye; 2 Rye>Tea; 1 Rye>Milk U2 => Milk | Rye
H5: both my phones wrote the same name, I wrote the old one back over an undone one: the undone one stays away
  1 Milk>Rye; 1 Milk>Rye; 1 Rye>Tea; 4 Tea>Milk; 4 Tea>Rye U4 => Milk | Tea
H5: the same with the old name that both had put back: the undone name over it does not come back
  1 Milk>Rye; 2 Rye>Milk; 2 Rye>Milk; 2 Milk>Tea; 5 Tea>Rye; 5 Tea>Milk U5 => Rye, Milk | Tea
H5: my other phone wrote back what my Undo did, over a name that both had written: one Undo takes that off
  1 Milk>Tea; 1 Milk>Tea; 3 Tea>Rye; 4 Rye>Tea; 4 Rye>Tea U4 => Milk | Rye
H4: she put the old name back and I wrote mine again: once that is undone, Undo still says that she changed the first
  1 Milk>Rye; Anna Rye>Milk; 3 Milk>Rye => Milk, Milk | Rye
H4: the same, but she wrote my name too after I did: it is hers, so Undo shows it
  1 Milk>Rye; Anna Milk>Rye; 3 Rye>Milk; 2 Rye>Milk U2 => Rye | Rye
H4: the same with a year that she had changed and put back
  1 Milk>Milk/1980; Anna Milk/1980>Milk/1985; Anna Milk/1985>Milk/1980; 4 Milk/1980>Milk; 2 Milk/1980>Milk U2 => Milk/1980 | Milk/1980
H5: two phones wrote the same name, one renamed it after that and undid that: the name goes with its older change
  1 Milk>Rye; 1 Rye>Tea; 1 Milk>Rye/1980; 1 Tea>Rye U3 => Rye, Milk | Tea/1980
H5: the same in an item that I added, with a year on the undone rename: undoing all takes the add back each time
  1 ->Milk; 2 Milk>Mine; 2 Mine>Rye/1970; 2 Milk>Mine; 2 Rye/1970>Mine U4 => Milk, - | Rye/1970
H5: the same after a tick that I undid: no name shows twice
  1 ->Milk; 2 Milk>Milk+; 2 Milk+>Milk U3; 2 Milk>Rye/1980; 2 Rye/1980>Mine/1980; 2 Milk>Rye/1980; 2 Mine/1980>Rye/1980 U6 => Milk, - | Mine/1980
H5: both my phones wrote the same name, and a year each: redoing all ends on my newest name each time
  1 ->Milk; 2 Milk>Milk/1980; 2 Milk>Tea/1970; 2 Milk/1980>Tea/1980; 2 Tea/1980>Mine => Mine/1970, Tea/1970, Tea/1980, Milk/1980, Milk, - | Mine
H5: both my phones undo their last change, on different names: undoing all once more does not end on a name of mine
  1 Milk>Rye; 1 Milk>Cola/1979; 1 Rye>Tea; 1 Tea>Rye U4; 1 Cola/1979>Milk U3 => Rye, Milk | Tea/1979
H5: both my phones wrote the same name, one took it off and the other undid its own, the later one: one still stands
  1 Milk>Rye; 1 Milk>Rye; 1 Rye>Milk; 1 Rye>Milk U3 => Rye, Milk | Milk
H5: the same, but the older one is undone: the name goes with it, as both wrote it
  1 Milk>Rye; 1 Milk>Rye; 1 Rye>Milk; 1 Rye>Milk U2 => Milk | Rye
H5: the later of two equal names is undone, with another one in between: each that stands has its step
  1 Milk>Rye; 1 Milk>Tea; 1 Rye>Tea; 1 Tea>Rye; 1 Tea>Rye U4 => Tea, Rye, Milk | Rye
H5: I put the old name back twice, the second time in vain, and rename it again: that can be undone
  1 Milk>Rye; 2 Rye>Milk U2; 1 Rye>Milk; 4 Milk>Rye; 1 Milk>Rye U4 => Milk | Rye
H5: the later of two equal names is undone, the older one has a year: both come back in one step
  1 Milk>Rye/1980; 1 Milk>Rye; 1 Rye/1980>Milk; 1 Rye>Milk U3 => Rye/1980, Milk | Milk
H5: the later of two equal names is undone, the older one is over hers: Undo gets back to hers
  Anna Milk>Oat; 2 Oat>Rye; 1 Milk>Rye; 2 Rye>Milk; 1 Rye>Milk U4 => Rye, Oat | Milk
H5: the same with a year, and the older one was undone and redone: Undo shows hers
  1 ->Milk; Anna Milk>Oat; 3 Oat>B/1980; 3 B/1980>Oat U4; 3 Oat>B/1980 R4; 2 Milk>B/1980; 7 B/1980>Milk/1980; 7 Milk/1980>Milk; 2 B/1980>Milk U7 => Milk/1980, B/1980, Oat, Oat | Milk
H5: I undo a rename in two steps and my other phone one below it: its year does not come back
  1 Milk>Rye/1980; 1 Milk>Milk/1970; 3 Rye/1970>Rye/1980 U3 Other; 1 Milk/1970>Tea; 3 Rye/1980>Milk U2 => Milk | Rye/1980
H4: she wrote my name after I did, and I put the old one back having seen that: undoing my name shows hers
  1 Milk>Rye; Anna Milk>Rye; 3 Rye>Milk; 3 Rye>Milk U2 => Rye | Rye
H4: the same, but she took it back and I wrote it again after that: then it is mine, so it does not come back
  1 Milk>Rye; Anna Milk>Rye; Anna Rye>Milk; 4 Milk>Rye; 5 Rye>Milk; 5 Rye>Milk U5 => Milk | Rye
H4: the same, with a rename in between that I undid: that Undo is no older change, so it is still hers
  1 Milk>Rye; Anna Milk>Rye; 3 Rye>Tea; 4 Tea>Rye U4; 5 Rye>Milk; 2 Rye>Milk U2 => Rye | Rye
H4: I put her name back, undo that and write it myself: it is still hers, also after a Redo of the first
  Anna Milk>Rye; 1 Milk>Rye; 3 Rye>Milk; 3 Rye>Milk U3; 5 Milk>Rye => Milk, Rye | Rye
H4: the same with her year, and a name of mine
  Anna Milk>Milk/1980; 1 Milk>Rye/1980; 3 Rye/1980>Rye; 3 Rye/1980>Milk U3; 3 Milk>Milk/1980 => Milk, Milk/1980 | Milk/1980
H4: I took her year off, she did too, and I put it back after my rename: undoing the year shows hers, which is none
  Anna Milk>Milk/1980; 2 Milk/1980>Milk; Anna Milk/1980>Milk; 4 Milk>Rye; 5 Rye>Rye/1980; 4 Milk>Milk/1980 U3 => Rye, Milk | Rye
H4: she wrote that name and put the old one back before I wrote it: it is mine, so it does not come back
  Anna Milk>Rye; Anna Rye>Milk; 3 Milk>Rye; 4 Rye>Milk; 3 Rye>Milk U4 => Milk | Rye
H5: my other phone put a name back from before my Redo of the add, unseen: undoing all still takes the item off
  1 ->Milk; 2 Milk>Rye; 3 Rye>Milk; 1 Milk>- U2; 5 ->Milk R2; 3 Milk>Rye U4; 5 Milk>Tea => Rye, Milk, - | Tea
"""

/** Of Anna's log no more than [History.stacks] asks for. */
private fun World.asked(): List<HistoryEntry> {
    val (changes, taps) = mine.partition { (it.undoes ?: it.redoes) == null }
    val undone = taps.mapNotNull { it.undoes }

    fun older(
        entry: HistoryEntry,
        edit: Edit,
    ) = edit.fields.mapNotNull { field ->
        val same = changes.filter { it.wrote(field, edit.before[field]) }
        val before = same.lastOrNull { it.id.toInt() < (entry.redoes ?: entry.id).toInt() }
        before.takeIf { same.any { change -> change.id in undone } }
    }
    return annas.filter { hers ->
        mine.any { entry ->
            val from = listOf(entry) + (entry.change as? Edit)?.let { older(entry, it) }.orEmpty()
            val end = mine.lastOrNull { it.redoes == entry.id } ?: entry
            hers.id.toInt() < end.id.toInt() && from.any { !it.saw(hers) }
        }
    }
}

private fun HistoryEntry.wrote(
    field: ItemField,
    value: Any?,
) = (change as? Edit)?.let { field in it.fields && it.after[field] == value } == true

/** A phone offline from the start: it edits or removes Milk once, and taps Undo and Redo of that. */
private fun oneChange(rnd: Random): World {
    val phone = World()
    val new = ItemFields("ABC".random(rnd).toString(), listOf(null, 1979).random(rnd))
    val remove = rnd.nextInt(5) == 0
    phone.offline(if (remove) Remove(phone.values(MILK), mine = false) else Edit(ItemFields(MILK), new))
    repeat(rnd.nextInt(5)) { phone.tap(undo = rnd.nextBoolean()) }
    return phone
}

/** What two [phones] of mine wrote since [seen] lands in turn, without what the server refuses, and its Undo. */
internal fun World.land(
    phones: List<World>,
    rnd: Random,
    seen: Int = START,
) {
    val logs = phones.map { phone -> phone.mine.filter { it.id.toInt() > seen }.toMutableList() }
    val landed =
        phones.map { phone ->
            phone.mine
                .map { it.id }
                .filter { it.toInt() <= seen }
                .associateWith { it }
        }
    val ids = landed.map { it.toMutableMap<String?, String>() }
    for (phone in logs.flatMapIndexed { phone, log -> log.map { phone } }.shuffled(rnd)) {
        val (next, known) = logs[phone].removeFirst() to ids[phone]
        val change = next.change
        val there = items[MILK]
        val refused = if (change is Add) there != null else there == null || (change as? SetHave)?.have == there.have
        if (refused || (next.undoes ?: next.redoes).let { it != null && it !in known }) continue
        known[next.id] =
            by(ME, MILK, change, seen) { it.copy(undoes = known[next.undoes], redoes = known[next.redoes]) }.id
    }
}

/** Undo and Redo of an item that both my phones changed, each before it saw what the other did. */
class TwoPhonesConflictsTest :
    FunSpec({
        for ((name, case) in CASES.trim().lines().chunked(2)) {
            val (history, shown, mine) = case.trim().split(" => ", " | ")
            test(name) { TapCase(name, history, shown, mine).check() }
        }

        test("H3: the same steps when a phone that had seen nothing has no base, and before my last entry has landed") {
            for ((_, case) in CASES.trim().lines().chunked(2)) {
                val world = World().play(case.trim().substringBefore(" => "))
                val steps = { mine: List<HistoryEntry> ->
                    val stacks = History.stacks(mine, others = mapOf(ANNA to world.annas))
                    (stacks.undo + stacks.redo).map { Triple(it.id, it.half, it.change) }
                }
                val noBase = world.mine.map { it.copy(base = it.base?.takeIf { base -> base.toEpochMilli() > START }) }
                val notLanded = world.mine.dropLast(1) + world.mine.last().copy(at = null)
                withClue(case) { listOf(noBase, notLanded).forEach { steps(it) shouldBe steps(world.mine) } }
            }
        }

        test("H4: nobody has looked whether she wrote the name too that my other phone took off: Undo stays on") {
            val world = World().play("1 Milk>Rye; 2 Rye>Milk; 1 Rye>Milk U2")
            History.stacks(world.mine).undo.map { it.id } shouldBe listOf("3")
            world.stacks().undo shouldBe emptyList()
        }

        test("H4: my other phone took my undone name off, and she writes it after that: there is no step") {
            val world = World().play("1 Milk>Rye; 2 Rye>Milk; 1 Rye>Milk U2; Anna Milk>Rye")
            world.stacks().undo shouldBe emptyList()
        }

        test("H3: the same steps with no more of her log than they ask for") {
            for ((_, case) in CASES.trim().lines().chunked(2)) {
                val world = World().play(case.trim().substringBefore(" => "))
                val asked = History.stacks(world.mine, others = mapOf(ANNA to world.asked()))
                withClue(case) { world.stacks() shouldBe asked }
            }
        }

        // trace: M3-11.1.3.1 ITEM-07.4
        test("Redo is off once another change of mine wrote over the Undo, but not when she did: that is said (H4)") {
            for (new in listOf("Rye", "Milk+")) {
                val world = World().play("1 Milk>$new; 1 Milk>$new; 1 $new>Milk U2; 1 $new>Milk U3")
                world.all(undo = false).size shouldBe 1
                world.text() shouldBe new
            }
            for ((history, end) in listOf(
                "1 Milk>-; 2 ->Milk U2; 3 Milk>Rye; 4 Rye>Milk U4; 3 Milk>- R2" to "-",
                "1 Milk>Rye; 2 Rye>Milk U2; 3 Milk>-; 4 ->Milk U4; 3 Milk>Rye R2" to "Rye",
                "1 Milk>-; 2 ->Milk U2; 3 Milk>-; 3 ->Milk U4; 3 Milk>- R2" to "-",
            )) {
                val world = World().play(history)
                world.stacks().offered.redo shouldBe false
                world.text() shouldBe end
            }
            val hers = World().play("1 Milk>Rye; 2 Rye>Milk U2; Anna Milk>Soy")
            hers.tap(undo = false) shouldBe StepPlan.ChangedSince
        }

        test("H5: many edits of all fields, all undone, below one that replaced her name: each step is there at once") {
            val world = World()
            val fields = List(40) { if (it == 0) ItemFields(MILK) else ItemFields("Mine $it", it, it) }
            for ((old, new) in fields.zipWithNext()) world.by(ME, MILK, Edit(old, new))
            val seen = world.clock
            world.by(ANNA, MILK, Edit(fields.last(), fields.last().copy(name = "Soy")))
            world.by(ME, MILK, Edit(fields.last(), ItemFields("Rye")), seen)
            // She wrote the name after all of these, so they take back only their years (H4).
            shouldCompleteWithin(30, TimeUnit.SECONDS) { world.all() } shouldBe listOf("Soy") + List(40) { "Mine 39" }
            world.values(MILK).fields shouldBe ItemFields("Mine 39")
        }
    })

/** Apart, so that PIT runs the quick tests above on a mutant without these random histories (#1770). */
class TwoPhonesRandomTest :
    FunSpec({
        // She writes first, then the entries of two phones of mine that are offline from the start land in turn.
        test("random: two phones that never saw each other: Undo all takes mine back, and ends the same each time") {
            checkAll(1000, Arb.long()) { seed ->
                val (rnd, world) = Random(seed) to World()
                repeat(rnd.nextInt(3)) {
                    val now = world.values(MILK).fields
                    val new = ItemFields(listOf("Oat", "Soy", MILK).random(rnd), listOf(null, 1985).random(rnd))
                    if (new != now) world.by(ANNA, MILK, Edit(now, new))
                }
                world.land(List(2) { oneChange(rnd) }, rnd)
                withClue("${world.mine} ${world.annas}") {
                    val ends = List(6) { world.all(undo = it % 2 == 0).let { world.state() } }
                    ends.drop(2) shouldBe ends.dropLast(2)
                    listOf("A", "B", "C") shouldNotContain ends.first()[MILK]?.fields?.name
                }
            }
        }
    })
