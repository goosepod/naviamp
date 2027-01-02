-- User data every release can hold. Only columns that exist in v2.8.0.
INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, password, native_token,
  authentication_mode, insecure_skip_tls_verification, custom_certificate_path, client_certificate_keystore_path,
  client_certificate_keystore_password, secondary_urls_json, custom_headers_json, selected_music_folder_ids_json, created_at_epoch_millis)
VALUES
 ('a', 'navidrome', 'namespace-a', 'Home', 'https://a.example.test', 'alice', 'token-a', 'salt-a', 'password-a', 'native-a',
  'password', 1, '/certs/a.pem', '/certs/a.p12', 'keystore-a', '["https://a.lan.example.test"]', '{"X-Proxy":"a"}', '["folder-1"]', 1),
 ('b', 'navidrome', 'namespace-b', 'Away', 'https://b.example.test', 'bob', 'token-b', 'salt-b', NULL, NULL,
  'token', 0, NULL, NULL, NULL, NULL, NULL, NULL, 2);

INSERT INTO playback_session_state(source_id, current_index, play_next_count, position_seconds, internet_radio_payload,
  now_playing_open, updated_at_epoch_millis, queue_groups_payload)
VALUES ('a', 3, 1, 42.5, '{"id":"r1","name":"Radio","streamUrl":"https://radio.example.test/stream","sourceId":"a"}', 1, 10,
  '[{"id":"g1","target":{"type":"Album","id":"al1"},"label":"Album","startIndex":0,"endIndexExclusive":3}]');
INSERT INTO playback_session_queue(source_id, queue_index, remote_track_id, payload)
VALUES
 ('a', 0, 't1', '{"id":"t1","title":"One","artistName":"Artist"}'),
 ('a', 1, 't2', '{"id":"t2","title":"Two","artistName":"Artist"}'),
 ('a', 2, 't3', '{"id":"t3","title":"Three","artistName":"Guest"}'),
 ('a', 3, 't1', '{"id":"t1","title":"One","artistName":"Artist"}'),
 ('a', 4, 't4', '{"id":"t4","title":"Four","artistName":"Artist","favoritedAtIso8601":"2026-04-04T00:00:00Z"}');

INSERT INTO library_artist(source_id, remote_artist_id, name, search_name, updated_at_epoch_millis)
VALUES ('a', 'ar1', 'Artist', 'artist', 20), ('a', 'ar2', 'Guest', 'guest', 20), ('b', 'ar1', 'Other', 'other', 21);
INSERT INTO library_album(source_id, remote_album_id, remote_artist_id, title, artist_name, search_title, search_artist_name,
  cover_art_id, release_year, updated_at_epoch_millis, original_release_year)
VALUES
 ('a', 'al1', 'ar1', 'Album', 'Artist', 'album', 'artist', 'c1', 2001, 20, 1999),
 ('b', 'al1', NULL, 'Elsewhere', 'Other', 'elsewhere', 'other', NULL, NULL, 21, NULL);
INSERT INTO library_track(source_id, remote_track_id, remote_album_id, remote_artist_id, title, artist_name, album_title,
  search_title, search_artist_name, favorited_at_iso8601, user_rating, updated_at_epoch_millis)
VALUES
 ('a', 't1', 'al1', 'ar1', 'One', 'Artist', 'Album', 'one', 'artist', '2026-01-01T00:00:00Z', 5, 20),
 ('a', 't2', 'al1', 'ar1', 'Two', 'Artist', 'Album', 'two', 'artist', NULL, NULL, 20),
 ('a', 't3', 'al1', 'ar2', 'Three', 'Guest', 'Album', 'three', 'guest', NULL, NULL, 20);
INSERT INTO library_track_artist_credit(source_id, remote_track_id, remote_artist_id, artist_name)
VALUES ('a', 't1', 'ar1', 'Artist'), ('a', 't2', 'ar1', 'Artist'), ('a', 't3', 'ar2', 'Guest');

INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, content_type, title, artist_id,
  artist_name, album_id, album_title, favorited_at_iso8601, downloaded_at_epoch_millis)
VALUES
 ('a', 't1', 'original', '/fixture/t1.flac', 100, 'audio/flac', 'One', 'ar1', 'Artist', 'al1', 'Album', '2026-01-01T00:00:00Z', 30),
 ('a', 't2', 'original', '/fixture/t2.flac', 120, 'audio/flac', 'Two', 'ar1', 'Artist', 'al1', 'Album', NULL, 31);
INSERT INTO keep_downloaded_collection(source_id, collection_kind, collection_id, name, remove_unneeded_files, updated_at_epoch_millis)
VALUES ('a', 'Playlist', 'p1', 'Road trip', 1, 40);
INSERT INTO keep_downloaded_collection_track(source_id, collection_kind, collection_id, remote_track_id)
VALUES ('a', 'Playlist', 'p1', 't1'), ('a', 'Playlist', 'p1', 't2');
INSERT INTO keep_downloaded_managed_track(source_id, remote_track_id) VALUES ('a', 't2');

INSERT INTO pending_provider_action(source_id, action_type, entity_id, bool_value, long_value, created_at_epoch_millis,
  last_attempt_at_epoch_millis, attempt_count, last_error)
VALUES
 ('a', 'track_favorite', 't2', 1, NULL, 50, 55, 2, 'offline'),
 ('a', 'submit_listen', 't1', NULL, 51000, 51, NULL, 0, NULL),
 ('a', 'report_now_playing', 't1', NULL, NULL, 52, 56, 1, 'offline');
INSERT INTO playback_history(source_id, remote_track_id, title, artist_name, album_title, duration_seconds, played_at_epoch_millis)
VALUES
 ('a', 't1', 'One', 'Artist', 'Album', 180, 60),
 ('a', 't2', 'Two', 'Artist', 'Album', 200, 61),
 ('b', 'b1', 'Elsewhere', 'Other', NULL, NULL, 62);
INSERT INTO playback_history(source_id, remote_track_id, title, artist_name, favorited_at_iso8601, played_at_epoch_millis)
VALUES ('a', 't5', 'Five', 'Artist', '2026-05-05T00:00:00Z', 63), ('a', 't3', 'Three', 'Guest', '2026-05-05T00:00:00Z', 64);
INSERT INTO track_lyrics_offset(source_id, remote_track_id, offset_millis, updated_at_epoch_millis)
VALUES ('a', 't1', -350, 70);
INSERT INTO playback_profile(source_id, target_type, target_id, transition_mode, crossfade_duration_seconds, replay_gain_mode,
  updated_at_epoch_millis)
VALUES ('a', 'Album', 'al1', 'Gapless', 4, 'Album', 80);
INSERT INTO radio_dj_preset(id, name, familiarity, artist_spread, same_decade_only, artist_run_mode, same_artist_run_length,
  other_artist_run_length, sort_order, created_at_epoch_millis, updated_at_epoch_millis)
VALUES ('dj1', 'Late night', 'Balanced', 'Wide', 1, 'Alternate', 2, 3, 0, 90, 91);

INSERT INTO favorite_artist_activity(source_id, remote_artist_id, artist_name, favorited_at_iso8601, favorite_active,
  last_radio_played_at_iso8601, updated_at_epoch_millis)
VALUES ('a', 'ar2', 'Guest', '2026-02-02T00:00:00Z', 1, '2026-03-03T00:00:00Z', 100);
INSERT INTO album_catalog_snapshot(source_id, catalog_key, albums_json, refreshed_at_epoch_millis)
VALUES
 ('a', '9:navidrome11:namespace-a8:folder-1', '[{"id":"al3","title":"99 Ways","artistName":"Guest","coverArtId":null,"recentlyAddedAtIso8601":"2025-05-05T00:00:00Z"},{"id":"al1","title":"Album","artistName":"Artist","coverArtId":"c1","recentlyAddedAtIso8601":"2024-04-04T00:00:00Z","releaseYear":2001,"originalReleaseYear":1999,"favoritedAtIso8601":"2026-01-02T00:00:00Z","releaseTypes":["album","live"],"explicitStatus":"Clean","artistCredits":[{"id":"ar1","name":"Artist"},{"id":null,"name":"Guest"}],"playCount":7,"lastPlayedAtIso8601":"2026-01-03T00:00:00Z"}]', 101),
 ('a', '9:navidrome11:namespace-a8:folder-9', '[{"id":"al1","title":"Album","artistName":"Artist","coverArtId":"c1","recentlyAddedAtIso8601":null},{"id":"al9","title":"Old folder","artistName":"Artist","coverArtId":null,"recentlyAddedAtIso8601":null,"favoritedAtIso8601":"favorite"}]', 90),
 ('b', '9:navidrome11:namespace-b', '[{"id":"al1","title":"Elsewhere","artistName":"Other","coverArtId":null,"recentlyAddedAtIso8601":null}]', 102);

INSERT INTO cached_response(cache_key, provider_id, resource_type, resource_id, payload, created_at_epoch_millis,
  last_accessed_epoch_millis)
VALUES ('response-1', 'navidrome', 'album', 'al1', '{"name":"Album"}', 102, 103);
INSERT INTO cached_lyrics(source_id, remote_track_id, lyric_source, synced, lines_json, display_artist, display_title,
  language, offset_millis, size_bytes, created_at_epoch_millis, last_accessed_epoch_millis)
VALUES ('a', 't1', 'Provider', 1, '[{"startMillis":1000,"text":"First line"}]', 'Artist', 'One', 'en', 25, 42, 104, 105);
INSERT INTO cached_online_lyrics(source_id, remote_track_id, online_provider_id, lyric_source, synced, lines_json,
  display_artist, display_title, language, offset_millis, size_bytes, created_at_epoch_millis, last_accessed_epoch_millis)
VALUES ('a', 't2', 'lrclib', 'LrcLib', 0, '[{"text":"Online line"}]', 'Artist', 'Two', 'en', 0, 24, 106, 107);
INSERT INTO cached_audio_waveform(source_id, remote_track_id, quality_key, audio_file_path, bucket_count, amplitudes_json,
  size_bytes, created_at_epoch_millis, last_accessed_epoch_millis)
VALUES ('a', 't1', 'original', '/fixture/t1.flac', 3, '[0.1,0.5,0.9]', 13, 108, 109);
INSERT INTO cached_image(url, bytes, size_bytes, created_at_epoch_millis, last_accessed_epoch_millis)
VALUES ('https://a.example.test/cover/c1', X'89504E4700FF', 6, 110, 111);
