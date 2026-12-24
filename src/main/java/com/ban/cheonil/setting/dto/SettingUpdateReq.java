package com.ban.cheonil.setting.dto;

import java.util.Map;

import jakarta.validation.constraints.NotNull;

public record SettingUpdateReq(@NotNull Map<String, Object> userConfig) {}
