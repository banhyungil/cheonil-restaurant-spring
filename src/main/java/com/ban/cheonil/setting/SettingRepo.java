package com.ban.cheonil.setting;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ban.cheonil.setting.entity.Setting;
import com.ban.cheonil.setting.entity.SettingCode;

public interface SettingRepo extends JpaRepository<Setting, SettingCode> {}
