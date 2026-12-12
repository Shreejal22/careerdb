package com.careerdb.application.dto;

public record FunnelDto(
        int applied,
        int replied,
        int interviewing,
        int offered
) {}