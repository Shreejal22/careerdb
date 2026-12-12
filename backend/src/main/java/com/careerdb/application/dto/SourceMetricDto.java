package com.careerdb.application.dto;

public record SourceMetricDto(
        String sourceName,
        int totalApplications,
        int eligibleApplications,
        int responses,
        double responseRate,
        double wilsonLower,
        double wilsonUpper,
        boolean notEnoughData
) {}