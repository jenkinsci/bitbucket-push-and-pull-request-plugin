/*******************************************************************************
 * The MIT License
 *
 * Copyright (C) 2018-2026, Christian Del Monte.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 * associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 ******************************************************************************/

package io.jenkins.plugins.bitbucketpushandpullrequest;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.util.FormValidation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Compiled {@code includedRegions} path matcher for {@link BitBucketPPRTrigger}. Regular
 * expressions are compiled once per instance; invalid lines are logged and skipped so a miswritten
 * saved configuration does not throw during webhook processing.
 */
@Restricted(NoExternalUse.class)
final class BitBucketPPRIncludedRegions {

  private static final Logger logger =
      Logger.getLogger(BitBucketPPRIncludedRegions.class.getName());
  private static final BitBucketPPRIncludedRegions EMPTY =
      new BitBucketPPRIncludedRegions(List.of());

  private final List<Pattern> patterns;

  private BitBucketPPRIncludedRegions(List<Pattern> patterns) {
    this.patterns = patterns;
  }

  static BitBucketPPRIncludedRegions of(@CheckForNull String raw) {
    List<String> lines = parseLines(raw);
    if (lines.isEmpty()) {
      return EMPTY;
    }
    List<Pattern> compiled = new ArrayList<>(lines.size());
    for (String line : lines) {
      try {
        compiled.add(Pattern.compile(line));
      } catch (PatternSyntaxException e) {
        logger.log(
            Level.WARNING,
            String.format(
                "Ignoring invalid includedRegions regular expression '%s': %s",
                line, e.getDescription()));
      }
    }
    if (compiled.isEmpty()) {
      logger.warning(
          "No valid regular expressions remained in includedRegions; restriction is not applied");
      return EMPTY;
    }
    return new BitBucketPPRIncludedRegions(List.copyOf(compiled));
  }

  static List<String> parseLines(@CheckForNull String regions) {
    if (regions == null || regions.isBlank()) {
      return List.of();
    }
    List<String> lines = new ArrayList<>();
    for (String line : regions.split("\\r?\\n")) {
      String trimmed = line.trim();
      if (!trimmed.isEmpty()) {
        lines.add(trimmed);
      }
    }
    return lines;
  }

  static FormValidation validate(@CheckForNull String value) {
    for (String line : parseLines(value)) {
      try {
        Pattern.compile(line);
      } catch (PatternSyntaxException e) {
        return FormValidation.error(
            "Invalid regular expression '" + line + "': " + e.getDescription());
      }
    }
    return FormValidation.ok();
  }

  boolean isEmpty() {
    return patterns.isEmpty();
  }

  boolean matches(@CheckForNull Collection<String> changedFiles) {
    if (patterns.isEmpty()) {
      return true;
    }
    if (changedFiles == null) {
      logger.fine("Changed files are unknown; includedRegions restriction is not applied");
      return true;
    }
    for (String path : changedFiles) {
      if (path == null || path.isBlank()) {
        continue;
      }
      for (Pattern pattern : patterns) {
        if (pattern.matcher(path).matches()) {
          return true;
        }
      }
    }
    return false;
  }
}
