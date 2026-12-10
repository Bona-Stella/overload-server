package com.overload.overload_server.appversion;

import java.math.BigInteger;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AppVersionController {
    private final String latest;
    private final String minimum;
    private final Version minimumVersion;

    AppVersionController(@Value("${OVERLOAD_APP_LATEST_VERSION:0.1.0}") String latest,
                         @Value("${OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION:0.1.0}") String minimum) {
        var parsedLatest = Version.parse(latest);
        minimumVersion = Version.parse(minimum);
        if (parsedLatest == null || minimumVersion == null || minimumVersion.compareTo(parsedLatest) > 0) {
            throw new IllegalArgumentException("Configure valid app versions with minimum supported at or below latest");
        }
        this.latest = latest;
        this.minimum = minimum;
    }

    @GetMapping("/api/v1/app-version")
    ResponseEntity<VersionPolicy> read(@RequestHeader(name = "X-App-Version", required = false) String current) {
        var version = Version.parse(current);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).varyBy("X-App-Version")
            .body(new VersionPolicy(latest, minimum, version != null && version.compareTo(minimumVersion) < 0));
    }

    record VersionPolicy(String latestVersion, String minimumSupportedVersion, boolean updateRequired) { }

    private record Version(BigInteger major, BigInteger minor, BigInteger patch) implements Comparable<Version> {
        private static final Pattern FORMAT = Pattern.compile("(0|[1-9][0-9]{0,15})\\.(0|[1-9][0-9]{0,15})\\.(0|[1-9][0-9]{0,15})");

        static Version parse(String value) {
            if (value == null) return null;
            var match = FORMAT.matcher(value);
            if (!match.matches()) return null;
            return new Version(new BigInteger(match.group(1)), new BigInteger(match.group(2)), new BigInteger(match.group(3)));
        }

        @Override
        public int compareTo(Version other) {
            int difference = major.compareTo(other.major);
            if (difference == 0) difference = minor.compareTo(other.minor);
            return difference == 0 ? patch.compareTo(other.patch) : difference;
        }
    }
}
