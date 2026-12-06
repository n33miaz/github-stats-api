package com.n33miaz.stats.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record WakaTimeAllTimeResponse(Data data) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(String text, double total_seconds,
                       @JsonProperty("is_up_to_date") Boolean upToDate,
                       @JsonProperty("percent_calculated") Integer percentCalculated) {
        public Data(String text, double totalSeconds) {
            this(text, totalSeconds, null, null);
        }
    }
}
