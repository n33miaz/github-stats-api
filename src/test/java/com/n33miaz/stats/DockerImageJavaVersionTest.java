package com.n33miaz.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.Test;

class DockerImageJavaVersionTest {

    private static final Pattern FROM = Pattern.compile(
            "(?im)^\\s*FROM\\s+(?:--\\S+\\s+)*(\\S+)(?:\\s+AS\\s+(\\S+))?");

    // Official JDK images start the tag with the major (21-jre-alpine); build tool
    // images carry it after the distribution name (3.9.9-eclipse-temurin-21).
    private static final Pattern JDK_TAG = Pattern.compile("^(\\d+)");
    private static final Pattern BUILD_TOOL_TAG = Pattern.compile("temurin-(\\d+)");

    @Test
    void everyImageUsesTheProjectJavaVersion() throws Exception {
        Map<String, String> majors = new LinkedHashMap<>();
        Set<String> stages = new HashSet<>();
        Matcher from = FROM.matcher(Files.readString(Path.of("Dockerfile"), StandardCharsets.UTF_8));
        while (from.find()) {
            String image = from.group(1);
            if (!stages.contains(image)) {
                majors.put(image, javaMajor(image));
            }
            if (from.group(2) != null) {
                stages.add(from.group(2));
            }
        }
        String expected = projectJavaVersion();

        assertThat(majors).isNotEmpty().allSatisfy((image, major) -> assertThat(major)
                .as("Java major of %s against java.version in pom.xml", image)
                .isEqualTo(expected));
    }

    private static String javaMajor(String image) {
        String reference = image.split("@", 2)[0];
        String name = reference.substring(reference.lastIndexOf('/') + 1);
        String[] parts = name.split(":", 2);
        if (parts.length < 2) {
            return "unknown";
        }
        Pattern pattern = parts[0].equals("eclipse-temurin") ? JDK_TAG : BUILD_TOOL_TAG;
        Matcher major = pattern.matcher(parts[1]);
        return major.find() ? major.group(1) : "unknown";
    }

    private static String projectJavaVersion() throws Exception {
        return XPathFactory.newInstance().newXPath().evaluate("/project/properties/java.version",
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of("pom.xml").toFile()));
    }
}
