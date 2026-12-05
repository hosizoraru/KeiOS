package com.gupdate.app;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Decides whether a starred repository is worth importing as a tracked Android app.
 *
 * <p>The first version scored everything that was not clearly "other" as Android, so a starred
 * list full of Home Assistant integrations and Magisk modules arrived as hundreds of rows of
 * "待确认". The rules below work the other way round: a repository has to prove it ships an
 * Android app, otherwise it is filed under 非 App and stays collapsed by default. Whatever happens,
 * every row carries the reason it was filed where it was, so nothing feels arbitrary.
 */
final class StarClassifier {

    /** Topics that mean "this is Home Assistant", not "this is an app". */
    private static final Set<String> HOME_TOPICS = new HashSet<>(Arrays.asList(
            "home-assistant", "homeassistant", "hass", "hacs", "lovelace", "esphome",
            "custom-components", "custom-component", "home-assistant-custom-component",
            "home-assistant-integration", "blueprint", "node-red", "tasmota", "zigbee",
            "zwave", "mushroom-cards", "card", "cards", "frontend-card"));

    /** Topics that mean "Magisk / kernel / ROM work", i.e. modules rather than apps. */
    private static final Set<String> MODULE_TOPICS = new HashSet<>(Arrays.asList(
            "magisk-module", "magiskmodule", "magisk-modules", "zygisk", "lsposed",
            "xposed-module", "kernel", "kernel-module", "kernelsu-module", "twrp", "recovery",
            "rom", "bootanimation", "gki", "ksu-module", "apatch-module"));

    /** Languages that practically never build an installable APK. */
    private static final Set<String> NON_APP_LANGUAGES = new HashSet<>(Arrays.asList(
            "python", "shell", "dockerfile", "jupyter notebook", "php", "ruby", "powershell",
            "hcl", "vim script", "makefile", "batchfile", "html", "css", "scss", "less",
            "vue", "svelte", "tex", "r", "matlab", "perl", "lua"));

    private static final String[] NON_APP_WORDS = {
            "home assistant", "home-assistant", "hassio", "lovelace", "esphome",
            "magisk module", "magisk 模块", "面具模块", "modules for magisk",
            "dotfiles", "awesome-", "cheatsheet", "roadmap", "interview", "leetcode",
            "学习笔记", "教程", "tutorial", "笔记", "wallpaper", "壁纸", "icon pack", "图标包",
            "kernel source", "内核源码", "rom ", "刷机", "bootanimation", "开机动画",
            "配置文件", "配置模板", "docker compose", "docker-compose", "helm chart",
            " cli ", "command line", "self-hosted", "obsidian", "vscode", "neovim",
            "npm package", "python library", "web ui for", "for linux", "desktop app",
    };

    private static final Set<String> APP_TOPICS = new HashSet<>(Arrays.asList(
            "android", "apk", "android-app", "androidapp", "f-droid", "fdroid",
            "android-application", "material-you", "jetpack-compose"));

    private static final Set<String> APP_LANGUAGES = new HashSet<>(Arrays.asList(
            "kotlin", "java", "dart"));

    private static final Set<String> MAYBE_LANGUAGES = new HashSet<>(Arrays.asList(
            "c#", "c++", "c", "rust", "go", "swift", "objective-c", "typescript",
            "javascript", "javascript/typescript"));

    private StarClassifier() {
    }

    static void classify(StarCandidate candidate) {
        if (candidate.archived) {
            candidate.quality = StarCandidate.Q_ARCHIVED;
            candidate.reason = "仓库已归档";
            return;
        }
        if (candidate.fork) {
            candidate.quality = StarCandidate.Q_ARCHIVED;
            candidate.reason = "Fork 仓库";
            return;
        }

        String language = candidate.language == null
                ? "" : candidate.language.trim().toLowerCase(Locale.ROOT);
        List<String> topics = candidate.topics;
        String text = (candidate.fullName() + " " + candidate.description + " "
                + candidate.language + " " + String.join(" ", topics)).toLowerCase(Locale.ROOT);
        boolean androidTopic = containsAny(topics, APP_TOPICS) || text.contains("android")
                || text.contains("安卓");

        // ---- hard exclusions, checked before any scoring ----
        String homeTopic = firstMatch(topics, HOME_TOPICS);
        if (homeTopic != null) {
            other(candidate, "Home Assistant 相关（topic: " + homeTopic + "）");
            return;
        }
        String moduleTopic = firstMatch(topics, MODULE_TOPICS);
        if (moduleTopic != null) {
            other(candidate, "Magisk / 内核模块（topic: " + moduleTopic + "）");
            return;
        }
        String word = firstWord(text, NON_APP_WORDS);
        if (word != null && !androidTopic) {
            other(candidate, "命中文档/模块类关键词「" + word.trim() + "」");
            return;
        }
        if (NON_APP_LANGUAGES.contains(language) && !androidTopic) {
            other(candidate, language + " 项目，不是 Android 应用");
            return;
        }

        // ---- positive evidence ----
        int score = 0;
        StringBuilder why = new StringBuilder();
        if (APP_LANGUAGES.contains(language)) {
            score += 3;
            why.append(candidate.language);
        } else if (MAYBE_LANGUAGES.contains(language)) {
            score += 1;
            why.append(candidate.language);
        }
        String appTopic = firstMatch(topics, APP_TOPICS);
        if (appTopic != null) {
            score += 3;
            if (why.length() > 0) why.append(" · ");
            why.append("topic ").append(appTopic);
        }
        if (text.contains("apk")) {
            score += 2;
            if (why.length() > 0) why.append(" · ");
            why.append("提到 APK");
        }
        if (androidTopic && !text.contains("apk") && (appTopic != null || APP_LANGUAGES.contains(language))) {
            // already counted through the language/topic bonus
            if (why.length() == 0) why.append("提到 Android");
        }

        if (score >= 3) {
            candidate.quality = StarCandidate.Q_APP;
            candidate.reason = why.length() == 0 ? "Android 线索充分" : why.toString();
        } else if (score >= 1) {
            candidate.quality = StarCandidate.Q_MAYBE;
            candidate.reason = (why.length() == 0 ? "线索不足" : why.toString()) + "，建议验证 APK";
        } else if (candidate.fromList) {
            // A Star List page carries no description or topics, so silence proves nothing.
            candidate.quality = StarCandidate.Q_MAYBE;
            candidate.reason = "列表页没有仓库描述，需手动确认";
        } else {
            other(candidate, "没有任何 Android / APK 线索");
        }
    }

    private static void other(StarCandidate candidate, String reason) {
        candidate.quality = StarCandidate.Q_OTHER;
        candidate.reason = reason;
    }

    private static boolean containsAny(List<String> topics, Set<String> needles) {
        for (String topic : topics) {
            if (needles.contains(topic.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static String firstMatch(List<String> topics, Set<String> needles) {
        for (String topic : topics) {
            if (needles.contains(topic.toLowerCase(Locale.ROOT))) return topic;
        }
        return null;
    }

    private static String firstWord(String text, String[] needles) {
        for (String needle : needles) {
            if (text.contains(needle)) return needle;
        }
        return null;
    }
}
