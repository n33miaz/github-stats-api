package com.n33miaz.stats.dto;

import java.util.List;

public record TopLanguageResponse(Data data) {
    public record Data(User user) {
    }

    public record User(Repositories repositories) {
    }

    public record Repositories(List<Node> nodes) {
    }

    public record Node(String name, Languages languages) {
    }

    public record Languages(List<Edge> edges) {
    }

    public record Edge(int size, LangNode node) {
    }

    public record LangNode(String name, String color) {
    }
}