//! Boundary-neutral result formatting.
//!
//! Both the C ABI ([`crate::ffi`]) and the JNI bridge ([`crate::jni_bridge`])
//! return the same JSON shapes, so the formatting lives here once.

use std::path::Path;

use crate::engine::Probe;
use crate::gma;
use crate::launch_plan::{Plan, Readiness};
use crate::localize::{self, Encoding};
use crate::renderer;

/// Escapes a string for embedding in a JSON string literal.
pub fn json_escape(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for c in value.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out
}

/// Resolves the renderer for this launch and reports the decision as JSON.
///
/// Shape: `{"vulkan":bool,"notice":string|null}`. May write the fallback
/// marker, exactly like the original launcher.
pub fn renderer_launch_json(files_dir: &Path, requested: bool, device_version: i32) -> String {
    let launch = renderer::prepare_launch(files_dir, requested, device_version);
    let notice = match &launch.notice {
        Some(n) => format!("\"{}\"", json_escape(n)),
        None => "null".to_owned(),
    };
    format!("{{\"vulkan\":{},\"notice\":{}}}", launch.vulkan, notice)
}

/// Reports a GMA archive's metadata as JSON, or `None` when it cannot be parsed.
///
/// Shape: `{"version":u8,"title":string,"author":string,"description":string,
/// "addon_version":u32,"files":u32,"allowed":u32,"rejected":u32}`.
pub fn gma_info_json(bytes: &[u8]) -> Option<String> {
    let archive = gma::parse(bytes).ok()?;
    let (allowed, rejected) = gma::partition_paths(&archive);
    Some(format!(
        "{{\"version\":{},\"title\":\"{}\",\"author\":\"{}\",\"description\":\"{}\",\"addon_version\":{},\"files\":{},\"allowed\":{},\"rejected\":{}}}",
        archive.version,
        json_escape(&archive.title),
        json_escape(&archive.author),
        json_escape(&archive.description),
        archive.addon_version,
        archive.entries.len(),
        allowed.len(),
        rejected.len()
    ))
}

/// Reports a launch plan as JSON: the command line, the environment and what
/// still blocks execution.
///
/// Shape: `{"ready":bool,"game_installed":bool,"blockers":[string],
/// "missing_entry_libraries":[string],"missing_engine_libraries":[string],
/// "library_dir":string,"command":string,"args":[string],"env":[string]}`.
pub fn launch_plan_json(plan: &Plan) -> String {
    format!(
        "{{\"ready\":{},\"game_installed\":{},\"blockers\":{},\"missing_entry_libraries\":{},\
         \"missing_engine_libraries\":{},\"library_dir\":\"{}\",\"command\":\"{}\",\"args\":{},\"env\":{}}}",
        plan.ready(),
        plan.readiness.game_installed,
        json_string_array(&plan.readiness.blockers()),
        json_string_array(&plan.readiness.missing_entry_libraries),
        json_string_array(&plan.readiness.missing_engine_libraries),
        json_escape(&plan.library_dir.to_string_lossy()),
        json_escape(&plan.command_line()),
        json_string_array(&plan.args),
        json_string_array(&plan.env_pairs())
    )
}

/// Renders a slice of strings as a JSON array literal.
pub fn json_string_array(items: &[String]) -> String {
    let inner: Vec<String> = items
        .iter()
        .map(|item| format!("\"{}\"", json_escape(item)))
        .collect();
    format!("[{}]", inner.join(","))
}

/// Reports readiness alone, for callers that only need the go/no-go decision.
///
/// Shape: `{"ready":bool,"blockers":[string]}`.
pub fn readiness_json(readiness: &Readiness) -> String {
    format!(
        "{{\"ready\":{},\"blockers\":{}}}",
        readiness.ready(),
        json_string_array(&readiness.blockers())
    )
}

/// Reports an engine library probe as JSON.
///
/// Shape: `{"all_loaded":bool,"entry_symbol":bool,"failed":[string],
/// "errors":[string],"loaded":[string],"unresolved":[string],
/// "libraries":[{"name":string,"loaded":bool,"error":string|null,
/// "entry_symbol":bool}]}`.
///
/// `unresolved` lists libraries that could not be mapped during a directory
/// warm-up, as `name: reason`.
pub fn engine_probe_json(probe: &Probe) -> String {
    let libraries: Vec<String> = probe
        .libraries
        .iter()
        .map(|lib| {
            let error = match &lib.error {
                Some(e) => format!("\"{}\"", json_escape(e)),
                None => "null".to_owned(),
            };
            format!(
                "{{\"name\":\"{}\",\"loaded\":{},\"error\":{},\"entry_symbol\":{}}}",
                json_escape(&lib.name),
                lib.loaded,
                error,
                lib.has_entry_symbol
            )
        })
        .collect();

    let unresolved: Vec<String> = probe
        .failed_to_load
        .iter()
        .map(|(name, error)| format!("{name}: {error}"))
        .collect();

    format!(
        "{{\"all_loaded\":{},\"entry_symbol\":{},\"failed\":{},\"errors\":{},\"loaded\":{},\"unresolved\":{},\"libraries\":[{}]}}",
        probe.all_loaded(),
        probe.entry_symbol_found(),
        json_string_array(&probe.failed()),
        json_string_array(&probe.errors()),
        json_string_array(&probe.loaded),
        json_string_array(&unresolved),
        libraries.join(",")
    )
}

/// Reports a font-provisioning run as JSON.
///
/// Shape: `{"ready":bool,"total":u32,"created":[string],"present":[string],
/// "missing":[string],"failed":[string]}`. Paths are relative to the game
/// directory, so the report is stable across installs.
pub fn fonts_report_json(report: &crate::fonts::FontReport) -> String {
    format!(
        "{{\"ready\":{},\"total\":{},\"created\":{},\"present\":{},\"missing\":{},\"failed\":{}}}",
        report.ready(),
        report.total(),
        json_string_array(&report.created),
        json_string_array(&report.present),
        json_string_array(&report.missing),
        json_string_array(&report.failed)
    )
}

/// Human-readable name of a detected encoding.
pub fn encoding_name(encoding: Encoding) -> &'static str {
    match encoding {
        Encoding::Utf8 => "utf-8",
        Encoding::Utf8Bom => "utf-8-bom",
        Encoding::Utf16Le => "utf-16le",
        Encoding::Utf16Be => "utf-16be",
    }
}

/// Reports a parsed localization table as JSON.
///
/// Shape: `{"ok":bool,"encoding":string,"count":usize,"entries":[[key,value],...]}`.
/// `ok` is false and `count` is 0 when the payload does not decode. Entries are
/// pairs rather than objects because Source keys are not unique in practice and
/// an object would silently drop the duplicates.
pub fn localization_report_json(bytes: &[u8]) -> String {
    let Some((encoding, entries)) = localize::parse_file(bytes) else {
        return "{\"ok\":false,\"encoding\":\"unknown\",\"count\":0,\"entries\":[]}".to_owned();
    };
    let pairs: Vec<String> = entries
        .iter()
        .map(|e| {
            format!(
                "[\"{}\",\"{}\"]",
                json_escape(&e.key),
                json_escape(&e.value)
            )
        })
        .collect();
    format!(
        "{{\"ok\":true,\"encoding\":\"{}\",\"count\":{},\"entries\":[{}]}}",
        encoding_name(encoding),
        entries.len(),
        pairs.join(",")
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn escapes_control_and_quote_characters() {
        assert_eq!(json_escape("a\"b"), "a\\\"b");
        assert_eq!(json_escape("a\\b"), "a\\\\b");
        assert_eq!(json_escape("a\nb"), "a\\nb");
        assert_eq!(json_escape("a\u{1}b"), "a\\u0001b");
        assert_eq!(json_escape("обычный"), "обычный");
    }

    #[test]
    fn gma_info_rejects_non_archive_input() {
        assert!(gma_info_json(b"not an addon").is_none());
    }

    #[test]
    fn renderer_json_is_well_formed() {
        let json = renderer_launch_json(Path::new("/nonexistent-dir-for-tests"), false, 0);
        assert!(json.starts_with('{') && json.ends_with('}'));
        assert!(json.contains("\"vulkan\":false"));
        assert!(json.contains("\"notice\":null"));
    }

    #[test]
    fn string_array_escapes_and_joins() {
        assert_eq!(json_string_array(&[]), "[]");
        assert_eq!(
            json_string_array(&["a".to_owned(), "b\"c".to_owned()]),
            "[\"a\",\"b\\\"c\"]"
        );
    }

    #[test]
    fn localization_report_reads_utf16le_and_names_the_encoding() {
        // Same shape as the retail tables: BOM, then quoted pairs.
        let mut payload = vec![0xFF, 0xFE];
        for unit in "\"lang\"\n{\n\"Token\" \"Value\"\n}\n".encode_utf16() {
            payload.extend_from_slice(&unit.to_le_bytes());
        }
        let json = localization_report_json(&payload);
        assert!(json.contains("\"ok\":true"), "{json}");
        assert!(json.contains("\"encoding\":\"utf-16le\""), "{json}");
        assert!(json.contains("[\"Token\",\"Value\"]"), "{json}");
        // The "lang" wrapper line must not become an entry.
        assert!(json.contains("\"count\":1"), "{json}");
    }

    #[test]
    fn localization_report_keeps_duplicate_keys() {
        // Source tables repeat keys in practice; an object shape would drop them.
        let payload = b"\"A\" \"1\"\n\"A\" \"2\"\n";
        let json = localization_report_json(payload);
        assert!(json.contains("\"count\":2"), "{json}");
    }

    #[test]
    fn localization_report_rejects_undecodable_input() {
        // Odd-length UTF-16LE body cannot be decoded.
        let payload = [0xFF, 0xFE, 0x41];
        let json = localization_report_json(&payload);
        assert!(json.contains("\"ok\":false"), "{json}");
    }

    #[test]
    fn launch_plan_json_reports_blockers() {
        use crate::launch::{Extras, Mode, Renderer};
        use crate::launch_plan::{plan, Request};

        let root = Path::new("/nonexistent-probe-root");
        let request = Request {
            shared_root: root.to_path_buf(),
            game_id: "garrysmod".to_owned(),
            library_candidates: vec![root.join("lib")],
            user_dir: root.join("user/garrysmod"),
            engine_content: root.join("common"),
            runtime_vpk: root.join("runtime.zip"),
            cache_dir: root.join("cache"),
            mode: Mode::new(1280, 720, true),
            heap_mb: 1024,
            renderer: Renderer::OpenGlEs,
            extras: Extras::parse(""),
        };

        let json = launch_plan_json(&plan(&request));
        assert!(json.starts_with('{') && json.ends_with('}'));
        assert!(json.contains("\"ready\":false"));
        assert!(json.contains("\"game_installed\":false"));
        assert!(json.contains("gameinfo.txt"));
        assert!(json.contains("\"command\":\"-game "));
        assert!(json.contains("SOURCEVR_GAME=garrysmod"));

        let readiness = readiness_json(&plan(&request).readiness);
        assert!(readiness.contains("\"ready\":false"));
        assert!(readiness.contains("gameinfo.txt"));
    }
}
