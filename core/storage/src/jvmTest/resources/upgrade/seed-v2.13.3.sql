-- Saved offline playlists, for releases that have these tables (v2.13.3 and later).
INSERT INTO offline_playlist(source_id, playlist_id, name, cover_art_id, duration_seconds, is_smart, comment, owner,
  retention, saved_at_epoch_millis)
VALUES ('a', 'p2', 'Flight', 'c2', 380, 1, 'For the plane', 'alice', 'KeepDownloaded', 120);
INSERT INTO offline_playlist_entry(source_id, playlist_id, position, remote_track_id, payload)
VALUES
 ('a', 'p2', 0, 't2', '{"id":"t2","title":"Two","artistName":"Artist"}'),
 ('a', 'p2', 1, 't1', '{"id":"t1","title":"One","artistName":"Artist"}');
