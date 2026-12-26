# Settings inventory and destination map (#878)

Every control in today's Settings and in the TV sheet, with its destination in the redesign and the
setting ID later work declares. There are 131 rows and 131 IDs. Read from the shared source at
`f19def770`.

- **String key** is today's title key in `values/strings.xml`. A key named under "On TV" is the TV
  label when it differs.
- **Condition** says "hidden" when the control is absent and "disabled" when it is shown but cannot
  be used. "Always" means neither happens.
- An editor is one row and one ID. Its inner fields are not separate settings.
- The Devices category is hidden unless Naviamp Connect is available. Android and Desktop supply it;
  iOS and tvOS do not. TV hides its Devices category by the same rule.

## Current categories

### Source

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Connections | `settings_source_connections_title` | Editor (list) | Disabled while connecting | Settings > Source > Connections | Servers & libraries | Connections | `servers.connections` | Yes: Sources (saved source rows, no edit or delete) |
| New connection | `settings_source_new_connection_button` | Action, opens the connection form | Disabled while connecting | Settings > Source > Connections | Servers & libraries | Connections | `servers.new_connection` | Yes: Sources (`tv_add_source`) |
| Automatic sync | `settings_sync_auto_sync` | Toggle | Hidden unless settings import/export and file selection are both available (Android, Desktop, iOS; not tvOS); disabled while connecting | Settings > Source > Settings Sync | App & language | Settings sync and transfer | `app.sync_auto` | No |
| Choose sync folder | `settings_sync_choose_folder` | Action | Same as Automatic sync | Settings > Source > Settings Sync | App & language | Settings sync and transfer | `app.sync_choose_folder` | No |
| Sync now | `settings_sync_now` | Action | Same as Automatic sync | Settings > Source > Settings Sync | App & language | Settings sync and transfer | `app.sync_now` | No |
| Export settings | `settings_sync_export_local` | Action | Same as Automatic sync | Settings > Source > Settings Sync | App & language | Settings sync and transfer | `app.sync_export_local` | No |
| Import settings and providers | `settings_sync_import_provider` | Action | Same as Automatic sync. A second button with the same action sits in the connection form | Settings > Source > Settings Sync | App & language | Settings sync and transfer | `app.sync_import` | No |

### Language

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Language | `settings_language_title` | Choice | Always | Settings > Language | App & language | Language | `app.language` | Yes: Display |

### Experience

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Remove played tracks | `settings_player_remove_played` | Toggle | Always | Settings > Experience > Player | Playback | Queue & controls | `playback.remove_played_tracks` | Yes: Playback (`tv_remove_played_tracks`) |
| Resume on output reconnect | `settings_player_resume_on_reconnect` | Toggle | Hidden unless the `resumeOnOutputReconnect` capability (Android only today) | Settings > Experience > Player | Playback | Queue & controls | `playback.resume_on_output_reconnect` | No |
| Previous button | `settings_player_previous_click_title` | Choice | Always | Settings > Experience > Player | Playback | Queue & controls | `playback.previous_button` | No |
| Up Next selection | `settings_player_up_next_title` | Choice | Always | Settings > Experience > Player | Playback | Queue & controls | `playback.up_next_selection` | No |
| Square album artwork | `settings_square_album_artwork` | Toggle | Always. Shown twice today (Player and Albums) | Settings > Experience > Player; Settings > Experience > Albums | Appearance | Artwork | `appearance.square_album_artwork` | Yes: Display |
| Fill Now Playing artwork | `settings_fill_now_playing_artwork` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.fill_artwork` | No |
| Show album year | `settings_now_playing_show_album_year` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.show_album_year` | Yes: Display |
| Album year | `settings_now_playing_year_title` | Choice | Disabled unless `now_playing.show_album_year` is on | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.album_year_format` | No |
| Show track cover | `settings_now_playing_show_track_cover` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.show_track_cover` | Yes: Display (`tv_prefer_track_artwork`) |
| Show bitrate and audio information | `settings_now_playing_show_audio_info` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.show_audio_info` | Yes: Display (`tv_show_audio_information`) |
| Show playback source | `settings_now_playing_show_playback_source` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.show_playback_source` | Yes: Display |
| Show volume bar | `settings_now_playing_show_volume_bar` | Toggle | Hidden unless the `softwareVolumeControl` capability (Desktop only today) | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.show_volume_bar` | No |
| Split-view background opacity | `settings_now_playing_split_background_opacity` | Slider | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.split_background_opacity` | No |
| Scroll track titles | `settings_now_playing_scroll_track` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.scroll_title` | No |
| Scroll artist names | `settings_now_playing_scroll_artist` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.scroll_artist` | No |
| Scroll album names | `settings_now_playing_scroll_album` | Toggle | Always | Settings > Experience > Player | Now Playing & lyrics | Now Playing display | `now_playing.scroll_album` | No |
| Generate waveforms | `settings_waveforms_generate` | Toggle | Always | Settings > Experience > Player > Waveforms | Now Playing & lyrics | Waveforms | `now_playing.waveforms` | No |
| Waveform detail | `settings_waveforms_detail_title` | Choice | Disabled unless `now_playing.waveforms` is on. Not gated on TV | Settings > Experience > Player > Waveforms | Now Playing & lyrics | Waveforms | `now_playing.waveform_detail` | Yes: Display (`tv_waveform_density`) |
| Online lyrics | `settings_lyrics_download` | Toggle | Always | Settings > Experience > Lyrics | Now Playing & lyrics | Lyrics | `lyrics.online` | Yes: Lyrics (`tv_online_lyrics`) |
| Download timing | `settings_lyrics_download_timing` | Choice | Always (not gated by `lyrics.online`) | Settings > Experience > Lyrics | Now Playing & lyrics | Lyrics | `lyrics.download_timing` | Yes: Lyrics (`tv_preferred_lyrics`) |
| Display timing | `settings_lyrics_display_timing` | Choice | Always | Settings > Experience > Lyrics | Now Playing & lyrics | Lyrics | `lyrics.display_timing` | Yes: Lyrics (`tv_lyrics_display`) |
| Lyrics search order | `settings_lyrics_search_order` | Editor (reorder) | Always | Settings > Experience > Lyrics | Now Playing & lyrics | Lyrics | `lyrics.search_order` | No |
| Radio method | `settings_related_sonic_similarity`, `radio_instant_mix` | Choice | Sonic Similarity option disabled unless the `sonicSimilarity` capability. No heading key exists; the two keys are the options | Settings > Experience > Radio | Library & radio | Radio | `radio.method` | Yes: Playback |
| Radio minimum | `settings_related_radio_minimum` | Slider | Always | Settings > Experience > Radio | Library & radio | Radio | `radio.minimum_tracks` | Yes: Playback |
| Autoplay | `settings_related_sonic_autoplay` | Toggle | Always | Settings > Experience > Radio | Library & radio | Radio | `radio.autoplay` | Yes: Playback |
| Autoplay minimum | `settings_related_autoplay_minimum` | Slider | Disabled unless `radio.autoplay` is on | Settings > Experience > Radio | Library & radio | Radio | `radio.autoplay_minimum_tracks` | Yes: Playback |
| Test similarity | `similarity_test` | Action | Disabled while running, without a current source, or when the provider lacks similarity diagnostics | Settings > Experience > Radio | Library & radio | Radio | `radio.similarity_test` | Yes: Playback |
| App background | `settings2_app_background_title` | Choice | Always | Settings > Experience > App Background | Appearance | Background | `appearance.background` | Yes: Display (`tv_background`) |
| Album blur amount | `tv_blur_amount` | Slider | Hidden unless `appearance.background` is album blur | Settings > Experience > App Background | Appearance | Background | `appearance.album_blur` | Yes: Display > Background |
| Aurora color steps | `aurora_color_steps` | Slider | Hidden unless `appearance.background` is Aurora | Settings > Experience > App Background | Appearance | Background | `appearance.aurora_color_steps` | Yes: Display > Background |
| Aurora gradient angle | `aurora_gradient_angle` | Slider | Hidden unless `appearance.background` is Aurora | Settings > Experience > App Background | Appearance | Background | `appearance.aurora_angle` | Yes: Display > Background |
| Aurora tone | `aurora_tone` | Choice | Hidden unless `appearance.background` is Aurora | Settings > Experience > App Background | Appearance | Background | `appearance.aurora_tone` | Yes: Display > Background |
| Background color (hex) | `settings2_color_hex` | Text field | Hidden unless `appearance.background` is single color | Settings > Experience > App Background | Appearance | Background | `appearance.color_hex` | No (TV shows a read-only preview, `tv_selected_color`) |
| Background hue | `tv_hue` | Slider | Hidden unless `appearance.background` is single color | Settings > Experience > App Background | Appearance | Background | `appearance.color_hue` | Yes: Display > Background |
| Background saturation | `tv_saturation` | Slider | Hidden unless `appearance.background` is single color | Settings > Experience > App Background | Appearance | Background | `appearance.color_saturation` | Yes: Display > Background |
| Background brightness | `tv_brightness` | Slider | Hidden unless `appearance.background` is single color | Settings > Experience > App Background | Appearance | Background | `appearance.color_brightness` | Yes: Display > Background |
| Font | `settings_font_title` | Editor (family, `settings_font_size_general_title`, `settings_font_size_now_playing_title`, installed fonts) | Always. Installed fonts (`settings_font_installed_title`) hidden except on Desktop | Settings > Experience > Font | Appearance | Font | `appearance.font` | Yes: Display (no installed fonts) |
| Album presentation | `settings2_album_presentation_title` | Choice | Always | Settings > Experience > Albums | Library & radio | Albums | `library.album_presentation` | No |
| Album sorting | `favorite_artists_sort_title` | Choice | Always. Writes `albumSortOrder`; see contradictions | Settings > Experience > Albums | Library & radio | Albums | `library.album_sort_order` | Yes: Display (`tv_album_sort_order`) |
| Separate release types | `settings2_separate_release_types` | Toggle | Always | Settings > Experience > Albums | Library & radio | Albums | `library.separate_release_types` | Yes: Display (`tv_group_albums_by_release_type`) |
| Home screen sections | `settings2_home_screen_title` | Editor (order, visibility, per-section layout) | Always | Settings > Experience > Home Screen | Library & radio | Home | `library.home_sections` | Yes: Home (order and visibility only; Mix Builders not listed) |
| Show artist information | `settings_show_artist_information` | Toggle | Always | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_information` | No |
| Show artist top tracks | `settings_show_artist_top_tracks` | Toggle | Always | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_top_tracks` | No |
| Top tracks limit | `settings_artist_top_tracks_limit` | Slider | Disabled unless `library.artist_top_tracks` is on | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_top_tracks_limit` | No |
| Show artist playlists | `settings_show_artist_playlists` | Toggle | Always | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_playlists` | No |
| Artist playlist layout | `settings_artist_playlist_layout` | Choice | Disabled unless `library.artist_playlists` is on | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_playlist_layout` | No |
| Artist appearance album layout | `settings_artist_appearance_album_layout` | Choice | Always | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_appearance_layout` | No |
| Artist page style | `settings_artist_page_style` | Choice | Always | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_page_style` | Yes: Display |
| Show artist logos | `settings_show_artist_logos` | Toggle | Disabled unless `library.artist_page_style` is Immersive (hidden on TV) | Settings > Experience > Artist details | Library & radio | Artist details | `library.artist_logos` | Yes: Display |
| fanart.tv personal key | `settings_fanart_tv_personal_key` | Text field, private | Disabled unless `library.artist_page_style` is Immersive | Settings > Experience > Artist details | Library & radio | Artist details | `library.fanart_tv_key` | No |
| fanart.tv credit | `settings_about_fanart_tv_credit` | Info with link | Always. Also under About > Thanks | Settings > Experience > Artist details; Settings > About > Thanks | About & diagnostics | About | `about.fanart_tv_credit` | Yes: About |
| Keyboard shortcuts | `settings2_keyboard_shortcuts_title` | Editor (enable, bindings, reset) | Hidden unless `desktopShortcutPlatform` is set (Desktop only) | Settings > Experience > Keyboard Shortcuts | App & language | Keyboard shortcuts | `app.keyboard_shortcuts` | No |
| Show album information | `settings_show_album_information` | Toggle | Always | Settings > Experience | Library & radio | Albums | `library.album_information` | No |
| Library swipe right | `settings2_swipe_library_right` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_library_right` | No |
| Library swipe left | `settings2_swipe_library_left` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_library_left` | No |
| Queue swipe right | `settings2_swipe_queue_right` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_queue_right` | No |
| Queue swipe left | `settings2_swipe_queue_left` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_queue_left` | No |
| Related swipe right | `settings2_swipe_related_right` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_related_right` | No |
| Related swipe left | `settings2_swipe_related_left` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_related_left` | No |
| Playlist edit swipe right | `settings2_swipe_playlist_edit_right` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_playlist_edit_right` | No |
| Playlist edit swipe left | `settings2_swipe_playlist_edit_left` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_playlist_edit_left` | No |
| Downloads swipe right | `settings2_swipe_downloads_right` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_downloads_right` | No |
| Downloads swipe left | `settings2_swipe_downloads_left` | Choice | Always | Settings > Experience > Swipe Actions | Now Playing & lyrics | Swipe actions | `now_playing.swipe_downloads_left` | No |
| Start playing on launch | `settings_start_playing_on_launch` | Toggle | Always | Settings > Experience | Playback | Queue & controls | `playback.start_on_launch` | No |
| Keep screen awake | `settings_keep_screen_awake` | Toggle | Hidden unless the host supplies a screen-awake effect (`LocalNaviampScreenAwakeUi.available`; Desktop can lack one) | Settings > Experience | App & language | Display | `app.keep_screen_awake` | Yes: Display |
| Hover tooltips | `settings2_show_hover_tooltips` | Toggle | Hidden unless the `hoverTooltips` capability (Desktop only) | Settings > Experience | Appearance | Desktop | `appearance.hover_tooltips` | No |
| Notify about updates | `settings2_notify_updates` | Toggle | Always (not gated by `applicationUpdates`) | Settings > Experience > Update Notifications | App & language | Updates | `app.update_notifications` | No |
| Update channel | `settings2_release_channel` | Choice | Hidden unless `app.update_notifications` is on | Settings > Experience > Update Notifications | App & language | Updates | `app.update_channel` | No |

### Playback

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Output device | `settings_playback_device_title` | Choice | Hidden unless `audioOutputDeviceSelectionAvailable` (Desktop only) | Settings > Playback > Audio Output | Audio quality | Audio output | `audio_quality.output_device` | No |
| Sample rate matching | `settings_sample_rate_matching_title` | Choice | Always. Strict conflicts with crossfade: prompts here, written unchecked on TV | Settings > Playback > Audio Output | Audio quality | Advanced audio | `audio_quality.sample_rate_matching` | Yes: Playback (`tv_sample_rate_matching`) |
| Resampling quality | `settings_sample_rate_converter_title` | Choice | Always | Settings > Playback > Audio Output | Audio quality | Advanced audio | `audio_quality.resampling_quality` | No |
| Stereo downmix | `settings_stereo_downmix_title` | Toggle | Hidden unless the `stereoDownmix` capability | Settings > Playback > Audio Output | Audio quality | Audio output | `audio_quality.stereo_downmix` | Yes: Playback (`tv_stereo_downmix`) |
| Wi-Fi and wired quality | `settings_quality_wifi_title` | Choice (codec and bitrate) | Always | Settings > Playback > Quality | Audio quality | Streaming quality | `audio_quality.wifi` | No |
| Mobile data quality | `settings_quality_mobile_title` | Choice (codec and bitrate) | Hidden unless `showMobileNetworkQuality` (Android only) | Settings > Playback > Quality | Audio quality | Streaming quality | `audio_quality.mobile_data` | No |
| Upgrade cached audio | `settings_quality_upgrade_cache_wifi_title` | Toggle | Always, on every platform | Settings > Playback > Quality | Audio quality | Streaming quality | `audio_quality.upgrade_cached` | No |
| Loudness leveling | `settings_replay_gain_title` | Choice | Disabled without the `replayGain` capability; hidden on TV without it | Settings > Playback > Loudness Leveling | Playback | Volume & sound | `playback.loudness_leveling` | Yes: Playback (`tv_replaygain`) |
| ReplayGain preamp | `settings_replay_gain_preamp_title` | Choice | Disabled without the `replayGain` capability | Settings > Playback > Loudness Leveling | Playback | Volume & sound | `playback.replay_gain_preamp` | No |
| ReplayGain inspector | `settings_replay_gain_inspector` | Toggle | Disabled without the `replayGain` capability | Settings > Playback > Loudness Leveling | Playback | Volume & sound | `playback.replay_gain_inspector` | No |
| Transition (today: Gapless) | `settings_gapless_title` | Toggle today; becomes Choice (Off, Gapless, Crossfade) | Disabled without both the `gapless` and `crossfade` capabilities; hidden on TV without `gapless` | Settings > Playback > Fades | Playback | Between songs | `playback.transition` | Yes: Playback (`tv_gapless_playback`, stays a toggle) |
| Crossfade length (today: Crossfade) | `settings_crossfade_title` | Choice today; becomes Slider | Disabled without the `crossfade` capability; hidden on TV without it. New layout: absent without it, and hidden unless `playback.transition` is Crossfade | Settings > Playback > Fades | Playback | Between songs | `playback.crossfade_length` | Yes: Playback |
| Albums (playback defaults) | `settings_album_playback_title` | Editor (dialog) | Always | Settings > Playback > Fades | Playback | Playback defaults | `playback.album_defaults` | Yes: Playback |
| Sleep timer fade | `settings_sleep_timer_fade_title` | Choice | Always | Settings > Playback > Fades | Playback | Between songs | `playback.sleep_timer_fade` | Yes: Playback |
| Equalizer | `settings_playback_equalizer_title` | Editor (enable, preset, bands, saved profiles) | Contents disabled without the `equalizer` capability | Settings > Playback > Equalizer | Playback | Volume & sound | `playback.equalizer` | No |
| Radio DJs | `settings_playback_radio_djs_title` | Editor | Always | Settings > Playback > Radio DJs | Library & radio | Radio | `library.radio_djs` | No |

### Downloads

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Saved file quality | `settings_downloads_saved_files_title` | Choice (codec and bitrate) | Always. Asks keep, re-download or cancel (`settings_downloads_change_quality_title`) when downloads exist | Settings > Downloads | Downloads & cache | Downloads | `downloads.quality` | No |
| Downloaded track playback | `settings_downloads_playback_title` | Choice | Always | Settings > Downloads | Downloads & cache | Downloads | `downloads.playback_preference` | No |
| Mobile data downloads | `settings_downloads_mobile_data` | Toggle | Hidden unless `showMobileNetworkQuality` (Android only) | Settings > Downloads | Downloads & cache | Downloads | `downloads.mobile_data` | No |
| Offline mode | `settings_downloads_offline_mode` | Toggle | Always | Settings > Downloads | Downloads & cache | Downloads | `downloads.offline_mode` | No |
| Download storage budget | `settings_downloads_storage_budget_title` | Choice | Always. Target of the existing change-limit link | Settings > Downloads | Downloads & cache | Downloads | `downloads.storage_budget` | No |
| Download location | `settings2_download_location` | Choice | Hidden when the host lists no locations | Settings > Downloads | Downloads & cache | Downloads | `downloads.location` | No |
| Download storage used | `settings_storage_title` | Info | Value hidden without a downloads diagnostic | Settings > Downloads | Downloads & cache | Downloads | `downloads.storage_summary` | No |

### Audio Cache

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Cache audio | `settings_audio_cache_enable` | Toggle | Always | Settings > Audio Cache | Downloads & cache | Temporary cache | `cache.enabled` | No |
| Prefetch on Wi-Fi | `settings_audio_cache_prefetch_unmetered_title` | Choice | Disabled unless `cache.enabled` is on | Settings > Audio Cache | Downloads & cache | Temporary cache | `cache.prefetch_unmetered` | No |
| Prefetch on metered networks | `settings_audio_cache_prefetch_metered_title` | Choice | Disabled unless `cache.enabled` is on | Settings > Audio Cache | Downloads & cache | Temporary cache | `cache.prefetch_metered` | No |
| Cache storage budget | `settings_audio_cache_budget_title` | Choice | Always (not gated by `cache.enabled`) | Settings > Audio Cache | Downloads & cache | Temporary cache | `cache.storage_budget` | No |
| Cache location | `settings2_cache_location` | Choice | Hidden when the host lists no locations | Settings > Audio Cache | Downloads & cache | Temporary cache | `cache.location` | No |
| Cache storage used | `settings_storage_title` | Info | Value hidden without an audio cache diagnostic | Settings > Audio Cache | Downloads & cache | Temporary cache | `cache.storage_summary` | No |

### Devices

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Device name | `connect_device_name` | Text field with Save (`connect_save_device_name`), private | Save disabled until the name changes | Settings > Devices | Connected devices | This device | `devices.device_name` | Yes: Devices (`tv_device_name`) |
| Connection recovery | `connect_recovery_retry`, `connect_recovery_open_settings` | Action | Hidden unless there is a connection problem | Settings > Devices | Connected devices | This device | `devices.recovery` | Yes: Devices |
| Let another device connect | `connect_let_another_device_connect` | Action, opens the code panel | Hidden unless the device can advertise | Settings > Devices | Connected devices | This device | `devices.show_code` | Yes: Devices |
| Connect a device | `connect_a_device` | Action, opens the scan, code and address panel | Hidden unless the device can discover | Settings > Devices | Connected devices | This device | `devices.connect_device` | Yes: Devices (`tv_find_naviamp_targets`, only if it can discover) |
| Stop controlling | `tv_stop_controlling_named` | Action | Hidden unless controlling a device; on TV also hidden unless it can discover | Settings > Devices | Connected devices | This device | `devices.stop_controlling` | Yes: Devices |
| Your devices | `connect_your_devices` | Editor (list: connect, accounts, rename, forget, address), private | Hidden when no device is trusted | Settings > Devices | Connected devices | Your devices | `devices.trusted_devices` | Yes: Devices (rename and forget only) |

### Debugging

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Debug logging | `settings_debug_logging` | Toggle | Always (`showDebugLogging` defaults to true) | Settings > Debugging | About & diagnostics | Diagnostics | `diagnostics.debug_logging` | No |
| View debug log | `debug_log_preview` | Action | Hidden unless the host passes the report actions | Settings > Debugging | About & diagnostics | Diagnostics | `diagnostics.debug_log` | No |
| Clear debug log | `debug_log_clear` | Action, confirmed | Same as View debug log | Settings > Debugging | About & diagnostics | Diagnostics | `diagnostics.clear_debug_log` | No |
| Diagnostics | `settings_debugging_title` | Info (rows) | Always; empty text when there is no data | Settings > Debugging | About & diagnostics | Diagnostics | `diagnostics.report` | Yes: Diagnostics |
| Stats for nerds | `settings2_open_stats_for_nerds` | Action | Hidden unless the host passes the action | Settings > Debugging | About & diagnostics | Diagnostics | `diagnostics.stats_for_nerds` | Yes: Diagnostics (`tv_stats_for_nerds`) |
| Refresh library index | `settings2_refresh_library_index` | Action, not confirmed | Always | Settings > Debugging > Local data | About & diagnostics | Local data | `diagnostics.refresh_library` | Yes: Diagnostics (`tv_refresh_library`) |
| Clear cache | `settings_local_clear_cache` | Action, confirmed | Always | Settings > Debugging > Local data | About & diagnostics | Local data | `diagnostics.clear_cache` | No |
| Clear library | `settings_local_clear_library` | Action, confirmed | Always | Settings > Debugging > Local data | About & diagnostics | Local data | `diagnostics.clear_library` | No |
| Reset database | `settings_local_reset_database` | Action, confirmed | Always | Settings > Debugging > Local data | About & diagnostics | Local data | `diagnostics.reset_database` | No |

### About

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Version and build | `settings_about_version_build` | Info | Always | Settings > About | About & diagnostics | About | `about.version` | Yes: About (`tv_shared_music_player_for_every_screen` row and `tv_build`) |
| Install source | `settings_about_install_source_value` | Info | Always | Settings > About | About & diagnostics | About | `about.install_source` | Yes: About (`settings_about_install_source`) |
| Update offer | `misc2_update_available_title` | Action | Hidden unless a newer release was found | Settings > About | About & diagnostics | About | `about.update_offer` | Yes: About |
| Thanks | `settings_about_thanks_title` | Destination | Always | Settings > About | About & diagnostics | About | `about.thanks` | Yes: About (`tv_open_source_libraries`, a count only) |
| Licenses | `settings_about_licenses_title` | Destination | Always | Settings > About | About & diagnostics | About | `about.licenses` | No |
| Changelog | `settings_about_changelog_title` | Destination | Always | Settings > About | About & diagnostics | About | `about.changelog` | Yes: About (shown inline) |

### TV only

| Control | String key | Kind | Condition | Old path | New category | New section | Setting ID | On TV |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Keep Now Playing controls visible | `tv_keep_now_playing_controls_visible` | Toggle | TV only | TV sheet > Display | Now Playing & lyrics | Now Playing display | `now_playing.keep_tv_controls_visible` | Yes: Display |
| Edit current source | `tv_edit_current_source` | Action | TV only; disabled unless connected. Elsewhere this is the edit button in `servers.connections` | TV sheet > Sources | Servers & libraries | Connections | `servers.edit_current` | Yes: Sources |
| Source status | `tv_status` | Info | TV only; hidden without a status. Elsewhere this is text in `servers.connections` | TV sheet > Sources | Servers & libraries | Connections | `servers.status` | Yes: Sources |
| Server version | `tv_server_version` | Info | TV only; hidden without a version | TV sheet > Diagnostics | About & diagnostics | Diagnostics | `diagnostics.server_version` | Yes: Diagnostics |
| Connection status | `tv_connection` | Info | TV only; hidden without a status | TV sheet > Diagnostics | About & diagnostics | Diagnostics | `diagnostics.connection_status` | Yes: Diagnostics |

## TV sheet rows

The root order stays Sources, Home, Display, Playback, Lyrics, Devices, Diagnostics, About.

| TV category | Setting IDs in today's order |
| --- | --- |
| Sources | `servers.connections` (one row per saved source), `servers.edit_current`, `servers.new_connection`, `servers.status` |
| Home | `library.home_sections` |
| Display | `app.language`, `appearance.font`, `app.keep_screen_awake`, `appearance.background`, `library.album_sort_order`, `appearance.square_album_artwork`, `library.separate_release_types`, `library.artist_page_style`, `library.artist_logos`, `now_playing.waveform_detail`, `now_playing.show_album_year`, `now_playing.show_audio_info`, `now_playing.show_playback_source`, `now_playing.show_track_cover`, `now_playing.keep_tv_controls_visible` |
| Display > Background | `appearance.aurora_tone`, `appearance.aurora_color_steps`, `appearance.aurora_angle`, `appearance.album_blur`, `appearance.color_hue`, `appearance.color_saturation`, `appearance.color_brightness` |
| Playback | `radio.method`, `radio.minimum_tracks`, `radio.autoplay`, `radio.autoplay_minimum_tracks`, `radio.similarity_test`, `playback.loudness_leveling`, `playback.transition`, `playback.crossfade_length`, `playback.album_defaults`, `playback.sleep_timer_fade`, `audio_quality.sample_rate_matching`, `audio_quality.stereo_downmix`, `playback.remove_played_tracks` |
| Lyrics | `lyrics.online`, `lyrics.download_timing`, `lyrics.display_timing` |
| Devices | `devices.device_name`, `devices.recovery`, `devices.show_code`, `devices.stop_controlling`, `devices.connect_device`, `devices.trusted_devices` |
| Diagnostics | `diagnostics.stats_for_nerds`, `diagnostics.refresh_library`, `diagnostics.server_version`, `diagnostics.connection_status`, `diagnostics.report` |
| About | `about.version`, `about.install_source`, `about.update_offer`, `about.thanks`, `about.changelog`, `about.fanart_tv_credit` |

## Controls the design does not place

These were placed by the same logic as the rest and need the owner's agreement.

| Control | Setting ID | Placed in | Reason |
| --- | --- | --- | --- |
| fanart.tv credit | `about.fanart_tv_credit` | About & diagnostics > About | Attribution fanart.tv requires; it is already About content. Keep it visible beside the personal key as well. |
| Connection recovery | `devices.recovery` | Connected devices > This device | Belongs with the connection it repairs, as today. |
| Clear debug log | `diagnostics.clear_debug_log` | About & diagnostics > Diagnostics | Acts on the log placed there. |
| Refresh library index | `diagnostics.refresh_library` | About & diagnostics > Local data | Sits with the other local data actions today. It is not destructive, so it needs no confirmation. |
| Install source | `about.install_source` | About & diagnostics > About | Reads with version and build. |
| Update offer | `about.update_offer` | About & diagnostics > About | Stays under the version it replaces; the notification setting is in App & language. |
| Edit current source | `servers.edit_current` | Servers & libraries > Connections | TV form of editing a connection. |
| Source status | `servers.status` | Servers & libraries > Connections | TV form of the connection status text. |
| Server version | `diagnostics.server_version` | About & diagnostics > Diagnostics | Read-only diagnostic. |
| Connection status | `diagnostics.connection_status` | About & diagnostics > Diagnostics | Read-only diagnostic. |

## Where the source and the design disagree

1. **Music folder selection.** The design lists it under Servers & libraries, but Settings has no
   such control. The connection form accepts `availableMusicFolders` and never uses it. Folders are
   chosen in the library source picker, on the Library page. It has no row or ID here. Adding it to
   Settings would be a new control.
2. **Favorite artist sort.** The design lists it under Albums. The Albums row labelled "Sorting"
   uses the key `favorite_artists_sort_title` but writes the album sort order, so it is recorded as
   `library.album_sort_order`. The real favorite artist sort is inside the Home editor, in the
   Favorite Artists section, and moves with `library.home_sections`. TV's label "Album sorting"
   (`tv_album_sort_order`) is the accurate one to reuse.
3. **Unreachable TV choice pages.** The design counts four. Five have no opening row:
   `AlbumBlurAmount`, `SingleColor`, `AuroraTone`, `AuroraColorSteps` and `AuroraAngle`. The plan's
   removal list leaves out `AuroraColorSteps`. All their settings remain reachable on the
   Background page.
4. **Unused composables.** The design counts six. Seven have no caller:
   `SharedCacheSettingsSection`, `DetentIntSettingsPageRow`, `DetentByteSettingsPageRow`,
   `DownloadQualitySettings`, `QualityValueRow`, `PlaybackToggleRow` and `AboutInfoRow`. Removing
   them also leaves `PlaybackOptionRow` and `DetentByteSettingsSlider` without a caller.
5. **Artist logos and fanart.tv key.** They are disabled outside the Immersive style today. The plan
   has them appear only for Immersive, which would be a change.
6. **Missing capability differs by surface.** Loudness, gapless and crossfade are disabled in
   Settings but hidden on TV.
7. **Radio method has no title key.** Only its two options and the page title "Radio"
   (`settings_experience_related_tracks_title`) exist, so a catalog title needs a new or reused key.
8. **Kinds outside the planned catalog type.** The planned control kinds are toggle, choice, slider,
   action and destination. Text fields and read-only information appear in this inventory and fit
   none of them.

## Rows that are not settings

- Navigation rows disappear with the old grouping: the Source subpages Connections and Settings
  Sync; the Experience pages Player, Lyrics, Radio, App Background, Font, Albums, Home Screen,
  Artist details, Keyboard Shortcuts, Swipe Actions and Update Notifications, with Waveforms under
  Player; and the Playback sections. Those that open an editor share that editor's ID.
- Option rows inside a choice page, dialog buttons and Back buttons belong to the setting that opens
  them.
- The connection form belongs to `servers.connections`: provider, authentication method, name,
  server URL, user, password or API key, TLS and client certificate options, fallback URLs, custom
  headers and the Aurral companion. The certificate fields depend on the connection capabilities.
  Addresses, user names and secrets are private and must never reach search.
- The crash notice, the radio notice and the per-item playback profile dialog share these files but
  open outside Settings.

## Counts

| Current category | Rows |
| --- | --- |
| Source | 7 |
| Language | 1 |
| Experience | 68 |
| Playback | 16 |
| Downloads | 7 |
| Audio Cache | 6 |
| Devices | 6 |
| Debugging | 9 |
| About | 6 |
| TV only | 5 |
| Total | 131 |

| New category | IDs |
| --- | --- |
| Playback | 13 |
| Audio quality | 7 |
| Downloads & cache | 13 |
| Appearance | 12 |
| Now Playing & lyrics | 28 |
| Library & radio | 20 |
| Servers & libraries | 4 |
| Connected devices | 6 |
| App & language | 10 |
| About & diagnostics | 18 |
| Total | 131 |

## Setting IDs

```text
servers.connections
servers.new_connection
app.sync_auto
app.sync_choose_folder
app.sync_now
app.sync_export_local
app.sync_import
app.language
playback.remove_played_tracks
playback.resume_on_output_reconnect
playback.previous_button
playback.up_next_selection
appearance.square_album_artwork
now_playing.fill_artwork
now_playing.show_album_year
now_playing.album_year_format
now_playing.show_track_cover
now_playing.show_audio_info
now_playing.show_playback_source
now_playing.show_volume_bar
now_playing.split_background_opacity
now_playing.scroll_title
now_playing.scroll_artist
now_playing.scroll_album
now_playing.waveforms
now_playing.waveform_detail
lyrics.online
lyrics.download_timing
lyrics.display_timing
lyrics.search_order
radio.method
radio.minimum_tracks
radio.autoplay
radio.autoplay_minimum_tracks
radio.similarity_test
appearance.background
appearance.album_blur
appearance.aurora_color_steps
appearance.aurora_angle
appearance.aurora_tone
appearance.color_hex
appearance.color_hue
appearance.color_saturation
appearance.color_brightness
appearance.font
library.album_presentation
library.album_sort_order
library.separate_release_types
library.home_sections
library.artist_information
library.artist_top_tracks
library.artist_top_tracks_limit
library.artist_playlists
library.artist_playlist_layout
library.artist_appearance_layout
library.artist_page_style
library.artist_logos
library.fanart_tv_key
about.fanart_tv_credit
app.keyboard_shortcuts
library.album_information
now_playing.swipe_library_right
now_playing.swipe_library_left
now_playing.swipe_queue_right
now_playing.swipe_queue_left
now_playing.swipe_related_right
now_playing.swipe_related_left
now_playing.swipe_playlist_edit_right
now_playing.swipe_playlist_edit_left
now_playing.swipe_downloads_right
now_playing.swipe_downloads_left
playback.start_on_launch
app.keep_screen_awake
appearance.hover_tooltips
app.update_notifications
app.update_channel
audio_quality.output_device
audio_quality.sample_rate_matching
audio_quality.resampling_quality
audio_quality.stereo_downmix
audio_quality.wifi
audio_quality.mobile_data
audio_quality.upgrade_cached
playback.loudness_leveling
playback.replay_gain_preamp
playback.replay_gain_inspector
playback.transition
playback.crossfade_length
playback.album_defaults
playback.sleep_timer_fade
playback.equalizer
library.radio_djs
downloads.quality
downloads.playback_preference
downloads.mobile_data
downloads.offline_mode
downloads.storage_budget
downloads.location
downloads.storage_summary
cache.enabled
cache.prefetch_unmetered
cache.prefetch_metered
cache.storage_budget
cache.location
cache.storage_summary
devices.device_name
devices.recovery
devices.show_code
devices.connect_device
devices.stop_controlling
devices.trusted_devices
diagnostics.debug_logging
diagnostics.debug_log
diagnostics.clear_debug_log
diagnostics.report
diagnostics.stats_for_nerds
diagnostics.refresh_library
diagnostics.clear_cache
diagnostics.clear_library
diagnostics.reset_database
about.version
about.install_source
about.update_offer
about.thanks
about.licenses
about.changelog
now_playing.keep_tv_controls_visible
servers.edit_current
servers.status
diagnostics.server_version
diagnostics.connection_status
```
