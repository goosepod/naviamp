package app.naviamp.domain.network

/**
 * User-Agent for requests to a media server that identifies its players by User-Agent, such as
 * Navidrome. It must not change between app versions: Navidrome matches a player by username,
 * client name, and the exact User-Agent, so a new value registers a new player and loses that
 * player's transcoding, scrobbling, and path settings. API requests and audio stream requests
 * send the same value so both resolve to one player.
 */
const val NaviampPlayerUserAgent = "Naviamp"
