package com.cosmotune.video.ui.settings

import androidx.compose.runtime.Composable
import com.cosmotune.ui.settings.SettingsCategory
import com.cosmotune.ui.settings.SettingsItem
import com.cosmotune.video.resources.*
import org.jetbrains.compose.resources.stringResource

/** The title is the exact localized key consumed by the common settings row. */
internal fun videoSetting(title: String, synonyms: String) = SettingsItem(
    id = "VIDEO|$title", title = title, category = SettingsCategory.VIDEO,
    keywords = listOf("Video YouTube", synonyms), group = when {
        synonyms.startsWith("caption") -> "Captions"
        synonyms.startsWith("sponsorblock") -> "SponsorBlock"
        else -> null
    },
)

@Composable
fun videoSettingsItems(): List<SettingsItem> = listOf(
    videoSetting(stringResource(Res.string.video_set_preset), "resolution playback quality preset"),
    videoSetting(stringResource(Res.string.video_set_quality_wifi), "wifi wireless quality playback resolution"),
    videoSetting(stringResource(Res.string.video_set_quality_mobile), "cellular data saving quality playback resolution"),
    videoSetting(stringResource(Res.string.video_set_codec), "decoder playback video format"),
    videoSetting(stringResource(Res.string.video_set_speed), "playback tempo rate"),
    videoSetting(stringResource(Res.string.video_set_remember_speed), "playback speed per video"),
    videoSetting(stringResource(Res.string.video_set_double_tap), "skip seek interval"),
    videoSetting(stringResource(Res.string.video_set_autoplay), "auto play next"),
    videoSetting(stringResource(Res.string.video_set_resume_short), "resume playback continue"),
    videoSetting(stringResource(Res.string.video_set_background_short), "background play audio screen off"),
    videoSetting(stringResource(Res.string.video_set_volume_boost), "loudness audio"),
    videoSetting(stringResource(Res.string.video_set_voice_boost), "dialogue vocals"),
    videoSetting(stringResource(Res.string.video_set_captions_language), "captions subtitles cc default language"),
    videoSetting(stringResource(Res.string.video_set_captions_size), "captions subtitles cc font size"),
    videoSetting(stringResource(Res.string.video_set_captions_color), "captions subtitles cc text color"),
    videoSetting(stringResource(Res.string.video_set_captions_place), "captions subtitles cc position top bottom"),
    videoSetting(stringResource(Res.string.video_set_captions_background_short), "caption background captions subtitles cc contrast"),
    videoSetting(stringResource(Res.string.video_set_sponsorblock_on_short), "sponsorblock skip sponsors ads"),
    videoSetting(stringResource(Res.string.video_set_sponsorblock_bar_short), "sponsorblock timeline segments"),
    videoSetting(stringResource(Res.string.video_set_sponsorblock_count), "sponsorblock count skips"),
    videoSetting(stringResource(Res.string.video_set_whole_labels), "sponsorblock whole video labels"),
    videoSetting(stringResource(Res.string.video_set_dearrow_titles_short), "dearrow titles clickbait"),
    videoSetting(stringResource(Res.string.video_set_dearrow_thumbs_short), "dearrow thumbnails clickbait"),
    videoSetting(stringResource(Res.string.video_set_title_case), "capitalization titles"),
    videoSetting(stringResource(Res.string.video_set_dislikes_show), "return youtube dislike"),
    videoSetting(stringResource(Res.string.video_set_hide_shorts), "hide shorts disable short videos remove reels"),
    videoSetting(stringResource(Res.string.video_set_hide_paid), "paid members subscriptions hide"),
    videoSetting(stringResource(Res.string.video_set_family), "parental controls restricted mode family"),
    videoSetting(stringResource(Res.string.video_set_filters), "block hidden words channels filters"),
    videoSetting(stringResource(Res.string.video_set_region), "country recommendations"),
    videoSetting(stringResource(Res.string.video_set_language), "content language"),
    videoSetting(stringResource(Res.string.video_set_proxy), "network proxy"),
    videoSetting(stringResource(Res.string.video_set_hide_comments), "hide comments discussion"),
    videoSetting(stringResource(Res.string.video_set_hide_up_next), "recommendations related videos up next"),
    videoSetting(stringResource(Res.string.video_set_hide_chat), "hide live chat"),
    videoSetting(stringResource(Res.string.video_set_clear_search), "delete search history"),
    videoSetting(stringResource(Res.string.video_set_import), "import library"),
    videoSetting(stringResource(Res.string.video_set_export), "export library"),
    videoSetting(stringResource(Res.string.video_set_auto_backup), "automatic backup library"),
    videoSetting(stringResource(Res.string.video_set_dl_ask_short), "download ask every time"),
    videoSetting(stringResource(Res.string.video_set_dl_reset), "reset download defaults"),
    videoSetting(stringResource(Res.string.video_set_dl_embed), "download embed metadata"),
    videoSetting(stringResource(Res.string.video_set_dl_cut), "download cut sponsorblock segments"),
    videoSetting(stringResource(Res.string.video_pause_history), "pause watch history"),
    videoSetting(stringResource(Res.string.video_clear_history), "clear delete watch history"),
    videoSetting(stringResource(Res.string.video_tvcode_title), "cast pair phone tv code"),
    videoSetting(stringResource(Res.string.video_home_use_account), "personalize account home feed"),
)
