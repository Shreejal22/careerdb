package com.careerdb.application.dto;

public record KaplanMeierPointDto(
        int days,
        double survivalProbability
) {}