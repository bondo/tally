package dk.bjarkebjarke.tally.data.shape

import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import java.time.Instant

/**
 * Every write the app sends, in the order the fixture lists them, built by the payload builders from placeholder
 * inputs.
 */
internal object WriteShapes {
    private const val USER = "users/{uid}"
    private const val HOUSEHOLD = "households/{householdId}"
    private const val MEMBER = "$HOUSEHOLD/members/{uid}"
    private const val TARGET = "$HOUSEHOLD/members/{targetUid}"
    private const val INVITE = "invites/{code}"
    private const val LIST = "lists/{listId}"
    private const val ITEM = "$LIST/items/{itemId}"
    private const val ORDER = "$LIST/order/hand"
    private const val LOG = "$LIST/history/{logId}"
    private const val ENTRY = "$LOG/changes/{entryId}"
    private const val MOVED = "{itemId}"
    private const val OTHER = "{otherItemId}"
    private val years = ItemFields("n", 1999, 2000)
    private val counted = ItemBatch(ItemChange.Create("i", true), ItemWrite.Create, 1, 1)
    private val created = ItemBatch(ItemChange.Create("i", false), ItemWrite.Create, 1, 0)
    private val ticked = ItemBatch(ItemChange.SetHave("i", true), ItemWrite.Update, 0, 1)
    private val removed = ItemBatch(ItemChange.Delete("i"), ItemWrite.Delete, -1, -1)
    private val at = Instant.EPOCH

    val all: List<WriteShape> =
        listOf(
            WriteShape("user.saveName", Method.SetMerge, USER, "self", null, UserPayloads.userName("n")),
            WriteShape("user.create", Method.SetMerge, USER, "self", null, UserPayloads.newUser("n")),
            WriteShape("user.rename", Method.Update, USER, "self", "user.rename", UserPayloads.userName("n")),
            WriteShape(
                "user.rename.member",
                Method.Update,
                MEMBER,
                "self",
                "user.rename",
                UserPayloads.memberName("n"),
            ),
            WriteShape("user.clearHousehold", Method.Update, USER, "self", null, UserPayloads.userHousehold(null)),
            WriteShape("user.delete", Method.Delete, USER, "self", null),
            WriteShape("user.pin", Method.Update, USER, "self", null, UserPayloads.pin("l")),
            WriteShape("user.unpin", Method.Update, USER, "self", null, UserPayloads.unpin("l")),
            WriteShape("user.archive", Method.Update, USER, "self", null, UserPayloads.archive("l")),
            WriteShape("user.unarchive", Method.Update, USER, "self", null, UserPayloads.unarchive("l")),
            WriteShape(
                "household.create",
                Method.Set,
                HOUSEHOLD,
                "creator",
                "household.create",
                HouseholdPayloads.household("u", "n"),
            ),
            WriteShape(
                "household.create.member",
                Method.Set,
                MEMBER,
                "creator",
                "household.create",
                HouseholdPayloads.ownerMember("n"),
            ),
            WriteShape(
                "household.create.user",
                Method.Update,
                USER,
                "creator",
                "household.create",
                UserPayloads.userHousehold("h"),
            ),
            WriteShape(
                "invite.create",
                Method.Set,
                INVITE,
                "member",
                "invite.create.window",
                HouseholdPayloads.invite("h", "u", at, "n"),
            ),
            WriteShape(
                "invite.create.window",
                Method.Update,
                HOUSEHOLD,
                "member",
                "invite.create.window",
                HouseholdPayloads.inviteCount("c", true),
            ),
            WriteShape(
                "invite.createCounted",
                Method.Set,
                INVITE,
                "member",
                "invite.create.counted",
                HouseholdPayloads.invite("h", "u", at, "n"),
            ),
            WriteShape(
                "invite.createCounted.household",
                Method.Update,
                HOUSEHOLD,
                "member",
                "invite.create.counted",
                HouseholdPayloads.inviteCount("c", false),
            ),
            WriteShape("invite.revoke", Method.Delete, INVITE, "member", null),
            WriteShape(
                "household.join.member",
                Method.Set,
                MEMBER,
                "invitee",
                "household.join",
                HouseholdPayloads.joinMember("n", "c"),
            ),
            WriteShape("household.join.invite", Method.Delete, INVITE, "invitee", "household.join"),
            WriteShape(
                "household.join.user",
                Method.Update,
                USER,
                "invitee",
                "household.join",
                UserPayloads.userHousehold("h"),
            ),
            WriteShape("household.leave.member", Method.Delete, MEMBER, "member", "household.leave"),
            WriteShape("household.leave.invite", Method.Delete, INVITE, "member", "household.leave"),
            WriteShape(
                "household.leave.user",
                Method.Update,
                USER,
                "member",
                "household.leave",
                UserPayloads.userHousehold(null),
            ),
            WriteShape(
                "member.remove.marker",
                Method.Set,
                "$HOUSEHOLD/removed/{targetUid}",
                "owner",
                "member.remove",
                HouseholdPayloads.removedMarker(),
            ),
            WriteShape("member.remove.member", Method.Delete, TARGET, "owner", "member.remove"),
            WriteShape("member.remove.invite", Method.Delete, INVITE, "owner", "member.remove"),
            WriteShape(
                "member.remove.markerDelete",
                Method.Delete,
                "$HOUSEHOLD/removed/{targetUid}",
                "owner",
                null,
            ),
            WriteShape(
                "household.transfer.household",
                Method.Update,
                HOUSEHOLD,
                "owner",
                "household.transfer",
                HouseholdPayloads.handOver("u"),
            ),
            WriteShape(
                "household.transfer.oldOwner",
                Method.Update,
                MEMBER,
                "owner",
                "household.transfer",
                HouseholdPayloads.role("member"),
            ),
            WriteShape(
                "household.transfer.newOwner",
                Method.Update,
                TARGET,
                "owner",
                "household.transfer",
                HouseholdPayloads.role("owner"),
            ),
            WriteShape("household.delete", Method.Update, HOUSEHOLD, "owner", null, HouseholdPayloads.tombstone()),
            WriteShape("household.cleanup.invite", Method.Delete, INVITE, "owner", "household.cleanup.invites"),
            WriteShape(
                "household.cleanup.removed",
                Method.Delete,
                "$HOUSEHOLD/removed/{targetUid}",
                "owner",
                "household.cleanup.removed",
            ),
            WriteShape("household.cleanup.member", Method.Delete, TARGET, "owner", "household.cleanup.members"),
            WriteShape(
                "household.selfHeal.marker",
                Method.Delete,
                "$HOUSEHOLD/removed/{targetUid}",
                "owner",
                "household.selfHeal.markers",
            ),
            WriteShape("household.selfHeal.member", Method.Delete, MEMBER, "member", null),
            WriteShape("list.create", Method.Set, LIST, "creator", null, ListPayloads.list("k", "n", "u", 1)),
            WriteShape("list.rename", Method.Update, LIST, "creator", null, ListPayloads.listName("n")),
            WriteShape("list.share", Method.Update, LIST, "creator", null, ListPayloads.sharedWith("h")),
            WriteShape("list.share.history", Method.Update, LIST, "creator", null, ListPayloads.sharedFromNow("h")),
            WriteShape("list.stopSharing", Method.Update, LIST, "creator", null, ListPayloads.sharedWith(null)),
            WriteShape("list.unshare", Method.Update, LIST, "creator", "list.unshare", ListPayloads.sharedWith(null)),
            WriteShape("list.flagDeleting", Method.Update, LIST, "creator", null, ListPayloads.deleting()),
            WriteShape("list.deleteItem", Method.Delete, ITEM, "creator", "list.delete.items"),
            WriteShape("list.delete.entry", Method.Delete, ENTRY, "creator", "list.delete.history"),
            WriteShape("list.delete.log", Method.Delete, LOG, "creator", "list.delete.history"),
            WriteShape("list.clearHistory", Method.Update, LIST, "creator", null, ListPayloads.historyCleared()),
            WriteShape("list.delete", Method.Delete, LIST, "creator", "list.delete"),
            WriteShape("list.delete.order", Method.Delete, ORDER, "creator", "list.delete"),
            WriteShape("order.start", Method.Set, ORDER, "member", "order.start", OrderPayloads.start(listOf("i"))),
            WriteShape("order.start.list", Method.Update, LIST, "member", "order.start", ListPayloads.sort("s")),
            WriteShape("list.sort", Method.Update, LIST, "member", null, ListPayloads.sort("s")),
            move("order.move", listOf(MOVED)),
            move("order.move.several", listOf(MOVED, OTHER)),
            move("order.move.takeOut", listOf(MOVED), setOf(OTHER)),
            move("order.move.back", emptyList(), setOf(MOVED)),
            WriteShape("item.create", Method.Set, ITEM, "member", "item.create", itemCreate()),
            WriteShape(
                "item.create.list",
                Method.Update,
                LIST,
                "member",
                "item.create",
                ItemPayloads.counts(created, "i"),
            ),
            WriteShape("item.create.had", Method.Set, ITEM, "member", "item.create.had", itemCreate(true)),
            WriteShape(
                "item.create.had.list",
                Method.Update,
                LIST,
                "member",
                "item.create.had",
                ItemPayloads.counts(counted, "i"),
            ),
            WriteShape("item.undo", Method.Set, ITEM, "member", "item.undo", itemUndo()),
            WriteShape(
                "item.undo.stamped",
                Method.Set,
                ITEM,
                "member",
                "item.undo",
                itemUndo(Sentinel.ServerTimestamp),
            ),
            WriteShape("item.undo.noAdder", Method.Set, ITEM, "member", "item.undo", itemUndo(createdBy = null)),
            WriteShape("item.undo.list", Method.Update, LIST, "member", "item.undo", ItemPayloads.counts(counted, "i")),
            WriteShape("item.edit", Method.Update, ITEM, "member", "item.edit", edit(years)),
            WriteShape(
                "item.edit.clearYear",
                Method.Update,
                ITEM,
                "member",
                "item.edit.clearYear",
                edit(ItemFields("n", null, 2000), ItemField.Name, ItemField.ReleaseYear),
            ),
            WriteShape(
                "item.tick",
                Method.Update,
                ITEM,
                "member",
                "item.tick",
                ItemPayloads.have(true) + ItemPayloads.stamp("u"),
            ),
            WriteShape("item.tick.list", Method.Update, LIST, "member", "item.tick", ItemPayloads.counts(ticked, "i")),
            WriteShape("item.delete", Method.Delete, ITEM, "member", "item.delete"),
            WriteShape(
                "item.delete.list",
                Method.Update,
                LIST,
                "member",
                "item.delete",
                ItemPayloads.counts(removed, "i"),
            ),
            WriteShape(
                "item.anonymise.account",
                Method.Update,
                ITEM,
                "self",
                "item.anonymise.account",
                ItemPayloads.anonymised(createdBy = true, updatedBy = true),
            ),
            WriteShape(
                "item.anonymise.former",
                Method.Update,
                ITEM,
                "member",
                "item.anonymise.former",
                ItemPayloads.anonymised(createdBy = true, updatedBy = true),
            ),
        ) + HistoryShapes.all

    /** An update() of `order/hand`; the item ids stay placeholders, as they are part of the field names. */
    private fun move(
        id: String,
        places: List<String>,
        takeOut: Set<String> = emptySet(),
    ) = WriteShape(id, Method.Update, ORDER, "member", null, OrderPayloads.move(places.associateWith { "p" }, takeOut))

    private fun itemCreate(have: Boolean = false) =
        ItemPayloads.item(NewItem("n", have, "u", Sentinel.ServerTimestamp, years.releaseYear, years.reReleaseYear)) +
            ItemPayloads.stamp("u")

    private fun itemUndo(
        createdAt: Any = at,
        createdBy: String? = "u",
    ) = ItemPayloads.item(NewItem("n", true, createdBy, createdAt, null, null)) + ItemPayloads.stamp("u")

    private fun edit(
        fields: ItemFields,
        vararg changed: ItemField = ItemField.entries.toTypedArray(),
    ) = ItemPayloads.edit(changed.toList(), fields) + ItemPayloads.stamp("u")
}
