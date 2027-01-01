-- User data that releases from v2.11.2 can also hold.
INSERT INTO download_job(source_id, job_id, request_json)
VALUES
 ('a', 'job-1', '{"sourceId":"a","job":{"id":"job-1","label":"Finished album","items":[{"track":{"id":"t1","title":"One","artistName":"Artist","albumTitle":"Album","durationSeconds":180,"coverArtId":null,"audioInfo":null,"replayGain":null},"status":"Completed"},{"track":{"id":"t2","title":"Two","artistName":"Artist","albumTitle":"Album","durationSeconds":180,"coverArtId":null,"audioInfo":null,"replayGain":null},"status":"Completed"},{"track":{"id":"t3","title":"Three","artistName":"Artist","albumTitle":"Album","durationSeconds":180,"coverArtId":null,"audioInfo":null,"replayGain":null},"status":"Completed"}],"status":"Completed"},"qualityKey":"original","replaceExisting":false,"manualRetention":true,"includeCompletedCount":true}'),
 ('a', 'job-2', '{"sourceId":"a","job":{"id":"job-2","label":"Running album","items":[{"track":{"id":"t1","title":"One","artistName":"Artist","albumTitle":"Album","durationSeconds":180,"coverArtId":null,"audioInfo":null,"replayGain":null},"status":"Completed"},{"track":{"id":"t2","title":"Two","artistName":"Artist","albumTitle":"Album","durationSeconds":180,"coverArtId":null,"audioInfo":null,"replayGain":null},"status":"Downloading"},{"track":{"id":"t3","title":"Three","artistName":"Artist","albumTitle":"Album","durationSeconds":180,"coverArtId":null,"audioInfo":null,"replayGain":null},"status":"Pending"}],"status":"Running"},"qualityKey":"original","replaceExisting":false,"manualRetention":true,"includeCompletedCount":true}');
-- Not the 'legacy' id the upgrade from v2.8.0 creates, so a lost row cannot pass as a derived one.
INSERT INTO download_retention(source_id, remote_track_id, retention_kind, retention_id)
VALUES ('a', 't1', 'Manual', 'user');
INSERT INTO keep_downloaded_collection(source_id, collection_kind, collection_id, name, remove_unneeded_files, artist_album_scope,
  updated_at_epoch_millis)
VALUES ('a', 'Artist', 'ar1', 'Artist', 0, 'FavoriteAlbums', 42);
INSERT INTO discovery_acquisition(source_id, account_key, request_key, payload, created_at_epoch_millis)
VALUES ('a', 'aurral-alice', 'request-1', '{"id":"request-1","artistId":"ar9","artistName":"Wanted","actionId":"album-9","albumRequest":true,"releaseTitle":"Next","operation":{"status":"Queued"},"phase":"Queued","createdAtMillis":130}', 130);
