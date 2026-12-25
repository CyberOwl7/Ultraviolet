package app.ultraviolet.language

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText

// Every text of core/twitch has a resource of its own here, so a new one without it doesn't compile.

@get:StringRes
internal val CoreText.resource: Int
    get() = when (this) {
        CoreText.HOURS -> R.string.core_hours
        CoreText.MINUTES -> R.string.core_minutes
        CoreText.SECONDS -> R.string.core_seconds
        CoreText.SOMEONE -> R.string.core_someone
        CoreText.TWO_NAMES -> R.string.core_two_names
        CoreText.THREE_NAMES -> R.string.core_three_names
        CoreText.SHARED_CHAT_ENDED -> R.string.core_shared_chat_ended
        CoreText.SHARED_CHAT_WITH -> R.string.core_shared_chat_with
        CoreText.SHARED_CHAT_STARTED -> R.string.core_shared_chat_started
        CoreText.OWN_HELD -> R.string.core_own_held
        CoreText.OWN_APPROVED -> R.string.core_own_approved
        CoreText.OWN_DENIED -> R.string.core_own_denied
        CoreText.OWN_EXPIRED -> R.string.core_own_expired
        CoreText.MODES_OFF -> R.string.core_modes_off
        CoreText.MODES_NOW -> R.string.core_modes_now
        CoreText.MODE_SUBS -> R.string.core_mode_subs
        CoreText.MODE_FOLLOWERS -> R.string.core_mode_followers
        CoreText.MODE_FOLLOWERS_FOR -> R.string.core_mode_followers_for
        CoreText.MODE_EMOTES -> R.string.core_mode_emotes
        CoreText.MODE_SLOW -> R.string.core_mode_slow
        CoreText.MODE_SLOW_FOR -> R.string.core_mode_slow_for
        CoreText.MODE_UNIQUE -> R.string.core_mode_unique
        CoreText.CANT_READ_CHAT -> R.string.core_cant_read_chat
        CoreText.NO_NOTICES -> R.string.core_no_notices
        CoreText.SUBSCRIBED -> R.string.core_subscribed
        CoreText.RESUBSCRIBED -> R.string.core_resubscribed
        CoreText.GIFTED_SUB -> R.string.core_gifted_sub
        CoreText.GIFTED_SUB_TO -> R.string.core_gifted_sub_to
        CoreText.GIFTED_SOME_SUBS -> R.string.core_gifted_some_subs
        CoreText.MODERATOR_ANNIVERSARY -> R.string.core_moderator_anniversary
        CoreText.GIFTED_DROPS -> R.string.core_gifted_drops
        CoreText.DONATED -> R.string.core_donated
        CoreText.DONATED_AMOUNT -> R.string.core_donated_amount
        CoreText.DONATED_TO -> R.string.core_donated_to
        CoreText.DONATED_AMOUNT_TO -> R.string.core_donated_amount_to
        CoreText.SOMETHING_NEW -> R.string.core_something_new
        CoreText.SOMETHING_NEW_BY -> R.string.core_something_new_by
        CoreText.MESSAGE_UNPINNED -> R.string.core_message_unpinned
        CoreText.MESSAGE_PINNED -> R.string.core_message_pinned
        CoreText.MESSAGE_PINNED_BY -> R.string.core_message_pinned_by
        CoreText.HYPE_CHAT_PINNED -> R.string.core_hype_chat_pinned
        CoreText.RAID_ABOUT_TO_START -> R.string.core_raid_about_to_start
        CoreText.RAID_CALLED_OFF -> R.string.core_raid_called_off
        CoreText.SHOUTOUT_TO -> R.string.core_shoutout_to
        CoreText.POLL -> R.string.core_poll
        CoreText.POLL_ENDED -> R.string.core_poll_ended
        CoreText.NO_VOTES -> R.string.core_no_votes
        CoreText.PREDICTION -> R.string.core_prediction
        CoreText.PREDICTION_CLOSED -> R.string.core_prediction_closed
        CoreText.PREDICTION_RESULT -> R.string.core_prediction_result
        CoreText.PREDICTION_CANCELED -> R.string.core_prediction_canceled
        CoreText.OUTCOME_SHARE -> R.string.core_outcome_share
        CoreText.HYPE_TRAIN_STARTED -> R.string.core_hype_train_started
        CoreText.HYPE_TRAIN_AT_LEVEL -> R.string.core_hype_train_at_level
        CoreText.HYPE_TRAIN_REACHED_LEVEL -> R.string.core_hype_train_reached_level
        CoreText.HYPE_TRAIN_ENDED -> R.string.core_hype_train_ended
        CoreText.HYPE_TRAIN_ENDED_AT_LEVEL -> R.string.core_hype_train_ended_at_level
        CoreText.HYPE_TRAIN_SOON -> R.string.core_hype_train_soon
        CoreText.HYPE_TRAIN_LEADER -> R.string.core_hype_train_leader
        CoreText.HYPE_TRAIN_LEADER_SUBS -> R.string.core_hype_train_leader_subs
        CoreText.HYPE_TRAIN_LEADER_BITS -> R.string.core_hype_train_leader_bits
        CoreText.HYPE_TRAIN_READY -> R.string.core_hype_train_ready
        CoreText.AD_BREAK -> R.string.core_ad_break
        CoreText.AD_BREAK_SCHEDULED -> R.string.core_ad_break_scheduled
        CoreText.AD_BREAK_BY -> R.string.core_ad_break_by
        CoreText.AD_BREAK_OF -> R.string.core_ad_break_of
        CoreText.AD_BREAK_OF_SCHEDULED -> R.string.core_ad_break_of_scheduled
        CoreText.AD_BREAK_OF_BY -> R.string.core_ad_break_of_by
        CoreText.STREAM_STARTED -> R.string.core_stream_started
        CoreText.STREAM_ENDED -> R.string.core_stream_ended
        CoreText.NEW_TITLE -> R.string.core_new_title
        CoreText.NEW_CATEGORY -> R.string.core_new_category
        CoreText.SUBSCRIBED_AT_TIER -> R.string.core_subscribed_at_tier
        CoreText.SUB_ENDED -> R.string.core_sub_ended
        CoreText.GIFTED_SUB_ENDED -> R.string.core_gifted_sub_ended
        CoreText.REDEMPTION_DONE -> R.string.core_redemption_done
        CoreText.REDEMPTION_REFUNDED -> R.string.core_redemption_refunded
        CoreText.CHARITY_STARTED -> R.string.core_charity_started
        CoreText.CHARITY_ENDED -> R.string.core_charity_ended
        CoreText.CHARITY_GOAL -> R.string.core_charity_goal
        CoreText.CHARITY_RAISED -> R.string.core_charity_raised
        CoreText.SHOUTOUT_FROM -> R.string.core_shoutout_from
        CoreText.BONUS_READY -> R.string.core_bonus_ready
        CoreText.REWARD_NEW -> R.string.core_reward_new
        CoreText.REWARD_REMOVED -> R.string.core_reward_removed
        CoreText.REWARD_CHANGED -> R.string.core_reward_changed
        CoreText.REWARD_WAS -> R.string.core_reward_was
        CoreText.REWARD_ON -> R.string.core_reward_on
        CoreText.REWARD_OFF -> R.string.core_reward_off
        CoreText.REWARD_PAUSED -> R.string.core_reward_paused
        CoreText.REWARD_UNPAUSED -> R.string.core_reward_unpaused
        CoreText.COMMUNITY_GOAL_NEW -> R.string.core_community_goal_new
        CoreText.COMMUNITY_GOAL_REMOVED -> R.string.core_community_goal_removed
        CoreText.COMMUNITY_GOAL_REACHED -> R.string.core_community_goal_reached
        CoreText.COMMUNITY_GOAL_OVER -> R.string.core_community_goal_over
        CoreText.GOAL_NEW -> R.string.core_goal_new
        CoreText.GOAL_REACHED -> R.string.core_goal_reached
        CoreText.GOAL_OVER -> R.string.core_goal_over
        CoreText.GOAL_OVER_AT -> R.string.core_goal_over_at
        CoreText.A_MODERATOR -> R.string.core_a_moderator
        CoreText.HELD_FOR_REVIEW -> R.string.core_held_for_review
        CoreText.HELD_BLOCKED_TERM -> R.string.core_held_blocked_term
        CoreText.HELD_LINK -> R.string.core_held_link
        CoreText.HELD_ALLOWED -> R.string.core_held_allowed
        CoreText.HELD_ALLOWED_UNKNOWN -> R.string.core_held_allowed_unknown
        CoreText.HELD_DENIED -> R.string.core_held_denied
        CoreText.HELD_DENIED_UNKNOWN -> R.string.core_held_denied_unknown
        CoreText.HELD_EXPIRED -> R.string.core_held_expired
        CoreText.HELD_EXPIRED_UNKNOWN -> R.string.core_held_expired_unknown
        CoreText.UNBAN_ASKED -> R.string.core_unban_asked
        CoreText.UNBAN_APPROVED -> R.string.core_unban_approved
        CoreText.UNBAN_DENIED -> R.string.core_unban_denied
        CoreText.UNBAN_WITHDRAWN -> R.string.core_unban_withdrawn
        CoreText.MONITORED_BY -> R.string.core_monitored_by
        CoreText.RESTRICTED_BY -> R.string.core_restricted_by
        CoreText.UNRESTRICTED_BY -> R.string.core_unrestricted_by
        CoreText.WARNING_READ -> R.string.core_warning_read
        CoreText.AUTOMOD_CHANGED -> R.string.core_automod_changed
        CoreText.AUTOMOD_CHANGED_LEVEL -> R.string.core_automod_changed_level
        CoreText.SHIELD_ON -> R.string.core_shield_on
        CoreText.SHIELD_OFF -> R.string.core_shield_off
        CoreText.RESTRICTED -> R.string.core_restricted
        CoreText.RESTRICTED_BECAUSE -> R.string.core_restricted_because
        CoreText.SUSPICIOUS -> R.string.core_suspicious
        CoreText.SUSPICIOUS_BECAUSE -> R.string.core_suspicious_because
        CoreText.EVADING_LIKELY -> R.string.core_evading_likely
        CoreText.EVADING_POSSIBLY -> R.string.core_evading_possibly
        CoreText.BANNED_ELSEWHERE -> R.string.core_banned_elsewhere
        CoreText.UNKNOWN_REASON -> R.string.core_unknown_reason
        CoreText.NO_ANSWER -> R.string.core_no_answer
        CoreText.NO_DATA -> R.string.core_no_data
        CoreText.TWITCH_ANSWERED -> R.string.core_twitch_answered
        CoreText.REFUSED -> R.string.core_refused
        CoreText.NOT_TAKEN -> R.string.core_not_taken
        CoreText.SHARE_NOT_CONFIRMED -> R.string.core_share_not_confirmed
        CoreText.NOT_A_CHANNEL_NAME -> R.string.core_not_a_channel_name
        CoreText.CANT_REPLY -> R.string.core_cant_reply
        CoreText.CHAT_SILENT -> R.string.core_chat_silent
        CoreText.CANT_JOIN_CHAT -> R.string.core_cant_join_chat
    }

@get:PluralsRes
internal val CoreCount.resource: Int
    get() = when (this) {
        CoreCount.DAYS -> R.plurals.core_days
        CoreCount.MORE_NAMES -> R.plurals.core_more_names
        CoreCount.FOLLOWED -> R.plurals.core_followed
        CoreCount.WERE_BANNED -> R.plurals.core_were_banned
        CoreCount.WERE_TIMED_OUT -> R.plurals.core_were_timed_out
        CoreCount.SHARED_CHAT_JOINED -> R.plurals.core_shared_chat_joined
        CoreCount.SHARED_CHAT_LEFT -> R.plurals.core_shared_chat_left
        CoreCount.WHOLE_HOURS -> R.plurals.core_whole_hours
        CoreCount.POINTS -> R.plurals.core_points
        CoreCount.FOLLOWERS -> R.plurals.core_followers
        CoreCount.SUBS -> R.plurals.core_subs
        CoreCount.NEW_SUBS -> R.plurals.core_new_subs
        CoreCount.SEEN_BY -> R.plurals.core_seen_by
        CoreCount.REWARD_NOW_COSTS -> R.plurals.core_reward_now_costs
        CoreCount.RESUBSCRIBED_MONTHS -> R.plurals.core_resubscribed_months
        CoreCount.GIFTED_SUBS -> R.plurals.core_gifted_subs
        CoreCount.MODERATOR_FOR -> R.plurals.core_moderator_for
        CoreCount.GIFTED_DROPS_TO -> R.plurals.core_gifted_drops_to
        CoreCount.RAIDING -> R.plurals.core_raiding
        CoreCount.POLL_WINNER -> R.plurals.core_poll_winner
        CoreCount.POLL_TIE -> R.plurals.core_poll_tie
        CoreCount.PREDICTION_PAID -> R.plurals.core_prediction_paid
        CoreCount.EARNED_WATCHING -> R.plurals.core_earned_watching
        CoreCount.EARNED_BONUS -> R.plurals.core_earned_bonus
        CoreCount.EARNED_RAID -> R.plurals.core_earned_raid
        CoreCount.EARNED_FOLLOWING -> R.plurals.core_earned_following
        CoreCount.EARNED_FOR -> R.plurals.core_earned_for
    }
