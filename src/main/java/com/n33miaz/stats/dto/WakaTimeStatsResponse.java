package com.n33miaz.stats.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record WakaTimeStatsResponse(Data data) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(
            List<Item> languages,
            List<Item> editors,
            @JsonProperty("human_readable_total") String humanReadableTotal) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(
            String name,
            double percent,
            String text) {
    }
}