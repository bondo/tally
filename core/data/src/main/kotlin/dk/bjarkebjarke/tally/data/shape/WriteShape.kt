package dk.bjarkebjarke.tally.data.shape

import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemField
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import java.time.Instant

/** How a write reaches the document (M2-76). */
internal enum class Method(
    val wire: String,
) {
    Set("set"),
    SetMerge("set-merge"),
    Update("update"),
    Delete("delete"),
}

/** A field value that is not data: the server's time, a counter step, a field removal. */
internal sealed interface Sentinel {
    data object ServerTimestamp : Sentinel

    data class Increment(
        val by: Long,
    ) : Sentinel

    data object Delete : Sentinel
}

/**
 * One write the app sends, as the rules see it (M2-76): its [path] template, [method], the [actor] it runs as, the
 * [batch] it commits in (null when alone) and its [fields] built from placeholder inputs. Only the shape is kept.
 */
internal data class WriteShape(
    val id: String,
    val method: Method,
    val path: String,
    val actor: String,
    val batch: String?,
    val fields: Map<String, Any?> = emptyMap(),
) {
    /** Each field's type name, as the fixture records it. */
    fun types(): Map<String, String> = fields.mapValues { (_, value) -> typeOf(value) }
}

internal fun typeOf(value: Any?): String =
    when (value) {
        null -> "null"
        is String -> "string"
        is Boolean -> "bool"
        is Int, is Long -> "int"
        is Instant -> "timestamp"
        Sentinel.ServerTimestamp -> "serverTimestamp"
        is Sentinel.Increment -> "increment"
        Sentinel.Delete -> "delete"
        else -> error("no shape type for ${value::class.simpleName}")
    }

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
                "household.transfer.household",
                Method.Update,
                HOUSEHOLD,
                "owner",
                "household.transfer",
                HouseholdPayloads.ownerUid("u"),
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
            WriteShape("list.create", Method.Set, LIST, "creator", null, ListPayloads.list("k", "n", "u", 1)),
            WriteShape("list.rename", Method.Update, LIST, "creator", null, ListPayloads.listName("n")),
            WriteShape("list.share", Method.Update, LIST, "creator", null, ListPayloads.sharedWith("h")),
            WriteShape("list.stopSharing", Method.Update, LIST, "creator", null, ListPayloads.sharedWith(null)),
            WriteShape("list.unshare", Method.Update, LIST, "creator", "list.unshare", ListPayloads.sharedWith(null)),
            WriteShape("list.flagDeleting", Method.Update, LIST, "creator", null, ListPayloads.deleting()),
            WriteShape("list.deleteItem", Method.Delete, ITEM, "creator", "list.delete.items"),
            WriteShape("list.delete", Method.Delete, LIST, "creator", null),
            WriteShape("item.create", Method.Set, ITEM, "member", "item.create", itemCreate()),
            WriteShape(
                "item.create.list",
                Method.Update,
                LIST,
                "member",
                "item.create",
                ItemPayloads.counts(created, "i"),
            ),
            WriteShape("item.undo", Method.Set, ITEM, "member", "item.undo", itemUndo()),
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
                ListPayloads.nulled(listOf("createdBy", "updatedBy")),
            ),
            WriteShape(
                "item.anonymise.former",
                Method.Update,
                ITEM,
                "member",
                "item.anonymise.former",
                ListPayloads.nulled(listOf("createdBy", "updatedBy")),
            ),
        )

    private fun itemCreate() =
        ItemPayloads.item(NewItem("n", false, "u", Sentinel.ServerTimestamp, years.releaseYear, years.reReleaseYear)) +
            ItemPayloads.stamp("u")

    private fun itemUndo() = ItemPayloads.item(NewItem("n", true, "u", at, null, null)) + ItemPayloads.stamp("u")

    private fun edit(
        fields: ItemFields,
        vararg changed: ItemField = ItemField.entries.toTypedArray(),
    ) = ItemPayloads.edit(changed.toList(), fields) + ItemPayloads.stamp("u")
}
