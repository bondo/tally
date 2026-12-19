package dk.bjarkebjarke.tally.data.shape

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
            WriteShape(
                "household.selfHeal.marker",
                Method.Delete,
                "$HOUSEHOLD/removed/{targetUid}",
                "owner",
                "household.selfHeal.markers",
            ),
            WriteShape("household.selfHeal.member", Method.Delete, MEMBER, "member", null),
        )
}
