package com.n33miaz.stats.dto;

import java.util.List;

public record GithubStatsDto(Data data) {
    public record Data(User user) {
    }

    public record User(
            String name,
            String login,
            PullRequests pullRequests,
            Issues issues,
            RepositoriesContributedTo repositoriesContributedTo,
            Followers followers,
            Repositories repositories,
            ContributionsCollection contributionsCollection) {
    }

    public record PullRequests(int totalCount) {
    }

    public record Issues(int totalCount) {
    }

    public record RepositoriesContributedTo(int totalCount) {
    }

    public record ContributionsCollection(ContributionCalendar contributionCalendar) {
    }

    public record ContributionCalendar(int totalContributions) {
    }

    public record Followers(int totalCount) {
    }

    public record Repositories(List<Node> nodes) {
    }

    public record Node(Stargazers stargazers) {
    }

    public record Stargazers(int totalCount) {
    }
}