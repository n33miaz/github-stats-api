package com.n33miaz.stats.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ListenBrainzResponse(Payload payload) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payload(
            List<Listen> listens,
            List<StatArtist> artists,
            @JsonProperty("release_groups") List<StatReleaseGroup> releaseGroups) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Listen(
            @JsonProperty("listened_at") Long listenedAt,
            @JsonProperty("track_metadata") TrackMetadata trackMetadata) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TrackMetadata(
            @JsonProperty("artist_name") String artistName,
            @JsonProperty("track_name") String trackName,
            @JsonProperty("release_name") String releaseName,
            @JsonProperty("mbid_mapping") MbidMapping mbidMapping) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MbidMapping(
            @JsonProperty("caa_id") Long caaId,
            @JsonProperty("caa_release_mbid") String caaReleaseMbid) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatArtist(
            @JsonProperty("artist_name") String artistName,
            @JsonProperty("listen_count") Integer listenCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatReleaseGroup(
            @JsonProperty("artist_name") String artistName,
            @JsonProperty("release_group_name") String releaseGroupName,
            @JsonProperty("caa_id") Long caaId,
            @JsonProperty("caa_release_mbid") String caaReleaseMbid,
            @JsonProperty("listen_count") Integer listenCount) {
    }
}
