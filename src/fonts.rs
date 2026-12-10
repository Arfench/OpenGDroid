//! Font asset provisioning for the engine UI.
//!
//! The engine resolves its interface fonts by a fixed relative path inside the
//! game tree: `platform/resource/linux_fonts/<name>.ttf` for the flat UI and
//! `vr_overlay/fonts/<name>.ttf` for the VR overlay. A retail Garry's Mod
//! install ships neither directory — the desktop build went through the system
//! font stack, so those files were never part of the game.
//!
//! On Android that shows up as a wall of `Failed to load custom font file` and
//! every menu label rendering blank, while the engine keeps running at full
//! frame rate. [`ensure`] fills the slots from fonts that *are* available: the
//! game's own `resource/fonts` (Roboto ships with Garry's Mod) and, failing
//! that, the Android system fonts.
//!
//! Existing files are never overwritten, so a user who dropped real DejaVu
//! builds into the tree keeps them.

use std::fs;
use std::path::{Path, PathBuf};

/// Directory (relative to the game dir) where the flat UI looks for fonts.
pub const FLAT_FONT_DIR: &str = "platform/resource/linux_fonts";

/// Directories the VR overlay reads its fonts from. Both are populated: which
/// one the engine probes depends on the content layout it was built against,
/// and an unused copy costs a few hundred kilobytes.
pub const VR_FONT_DIRS: &[&str] = &["vr_overlay/fonts", "platform/resource/vr_overlay/fonts"];

/// One engine font slot and the files that can fill it, in preference order.
///
/// A source beginning with `/` is an absolute path; anything else is resolved
/// against the game directory. Roboto is the fallback because Garry's Mod
/// itself ships it, and the Android system fonts are the last resort so a
/// trimmed install still gets readable text.
pub struct Slot {
    /// File name the engine asks for.
    pub name: &'static str,
    /// Candidates that can be copied into the slot.
    pub sources: &'static [&'static str],
}

pub const SLOTS: &[Slot] = &[
    Slot {
        name: "dejavusans.ttf",
        sources: &[
            "resource/fonts/Roboto-Regular.ttf",
            "/system/fonts/Roboto-Regular.ttf",
            "/system/fonts/DroidSans.ttf",
        ],
    },
    Slot {
        name: "dejavusans-bold.ttf",
        sources: &[
            "resource/fonts/Roboto-Bold.ttf",
            "/system/fonts/Roboto-Bold.ttf",
            "/system/fonts/DroidSans-Bold.ttf",
        ],
    },
    Slot {
        name: "dejavusans-oblique.ttf",
        sources: &[
            "resource/fonts/Roboto-Italic.ttf",
            "/system/fonts/Roboto-Italic.ttf",
            "/system/fonts/DroidSans.ttf",
        ],
    },
    Slot {
        name: "dejavusans-boldoblique.ttf",
        sources: &[
            "resource/fonts/Roboto-BoldItalic.ttf",
            "/system/fonts/Roboto-BoldItalic.ttf",
            "/system/fonts/Roboto-Bold.ttf",
            "/system/fonts/DroidSans-Bold.ttf",
        ],
    },
    Slot {
        name: "liberationmono-regular.ttf",
        sources: &[
            "resource/fonts/Roboto-Regular.ttf",
            "/system/fonts/DroidSansMono.ttf",
            "/system/fonts/Roboto-Regular.ttf",
        ],
    },
];

/// What [`ensure`] did, so the launcher can log it and a caller can tell a
/// complete install from a half-filled one.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct FontReport {
    /// Slots that were empty and are now filled.
    pub created: Vec<String>,
    /// Slots that already held a file and were left alone.
    pub present: Vec<String>,
    /// Slots with no usable source anywhere.
    pub missing: Vec<String>,
    /// Slots where the copy itself failed (permissions, full disk).
    pub failed: Vec<String>,
}

impl FontReport {
    /// True when every slot holds a file.
    pub fn ready(&self) -> bool {
        self.missing.is_empty() && self.failed.is_empty()
    }

    /// Total number of slots considered, across every target directory.
    pub fn total(&self) -> usize {
        self.created.len() + self.present.len() + self.missing.len() + self.failed.len()
    }
}

/// Resolves a source entry: absolute stays as-is, relative joins the game dir.
fn resolve(game_dir: &Path, source: &str) -> PathBuf {
    if source.starts_with('/') {
        PathBuf::from(source)
    } else {
        game_dir.join(source)
    }
}

/// Every directory the engine reads fonts from, relative to the game dir.
fn target_dirs() -> Vec<&'static str> {
    let mut dirs = vec![FLAT_FONT_DIR];
    dirs.extend_from_slice(VR_FONT_DIRS);
    dirs
}

/// Fills every missing font slot under `game_dir`.
///
/// Cheap to call on every launch: an existing file short-circuits with a stat
/// and nothing is rewritten.
pub fn ensure(game_dir: &Path) -> FontReport {
    let mut report = FontReport::default();

    for dir in target_dirs() {
        let target_dir = game_dir.join(dir);
        for slot in SLOTS {
            let target = target_dir.join(slot.name);
            let slot_path = format!("{dir}/{}", slot.name);

            if target.is_file() {
                report.present.push(slot_path);
                continue;
            }

            let Some(source) = slot
                .sources
                .iter()
                .map(|s| resolve(game_dir, s))
                .find(|p| p.is_file())
            else {
                report.missing.push(slot_path);
                continue;
            };

            let copied =
                fs::create_dir_all(&target_dir).is_ok() && fs::copy(&source, &target).is_ok();
            if copied {
                report.created.push(slot_path);
            } else {
                report.failed.push(slot_path);
            }
        }
    }

    report
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(name);
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    /// Creates `<game>/resource/fonts` with the Roboto files the slots use.
    fn fake_install(game: &Path) {
        let fonts = game.join("resource/fonts");
        fs::create_dir_all(&fonts).unwrap();
        for name in [
            "Roboto-Regular.ttf",
            "Roboto-Bold.ttf",
            "Roboto-Italic.ttf",
            "Roboto-BoldItalic.ttf",
        ] {
            fs::write(fonts.join(name), format!("stub:{name}")).unwrap();
        }
    }

    #[test]
    fn fills_every_slot_from_the_game_fonts() {
        let game = tmp("opengdroid_fonts_fill");
        fake_install(&game);

        let report = ensure(&game);

        assert!(report.ready(), "every slot must be filled: {report:?}");
        assert!(report.present.is_empty());
        assert_eq!(
            report.created.len(),
            SLOTS.len() * target_dirs().len(),
            "each slot is created in each target directory"
        );
        let flat = game.join(FLAT_FONT_DIR).join("dejavusans.ttf");
        assert_eq!(fs::read_to_string(flat).unwrap(), "stub:Roboto-Regular.ttf");

        let _ = fs::remove_dir_all(&game);
    }

    #[test]
    fn leaves_existing_files_alone() {
        let game = tmp("opengdroid_fonts_keep");
        fake_install(&game);
        let flat = game.join(FLAT_FONT_DIR);
        fs::create_dir_all(&flat).unwrap();
        fs::write(flat.join("dejavusans.ttf"), "hand placed").unwrap();

        let report = ensure(&game);

        assert!(report.ready());
        assert_eq!(
            report.present,
            vec![format!("{FLAT_FONT_DIR}/dejavusans.ttf")]
        );
        assert_eq!(
            fs::read_to_string(flat.join("dejavusans.ttf")).unwrap(),
            "hand placed",
            "a user-supplied font must survive"
        );

        let _ = fs::remove_dir_all(&game);
    }

    #[test]
    fn second_run_creates_nothing() {
        let game = tmp("opengdroid_fonts_idempotent");
        fake_install(&game);

        let first = ensure(&game);
        let second = ensure(&game);

        assert!(!first.created.is_empty());
        assert!(
            second.created.is_empty(),
            "a warm tree must not be rewritten: {second:?}"
        );
        assert_eq!(second.present.len(), first.created.len());

        let _ = fs::remove_dir_all(&game);
    }

    #[test]
    fn reports_slots_with_no_source() {
        let game = tmp("opengdroid_fonts_empty");
        // No resource/fonts and no system fonts reachable from the temp dir,
        // but /system/fonts does exist on the test host only if it is Linux.
        let report = ensure(&game);

        assert!(!report.created.is_empty() || !report.missing.is_empty());
        assert_eq!(
            report.total(),
            SLOTS.len() * target_dirs().len(),
            "every slot must be accounted for exactly once"
        );

        let _ = fs::remove_dir_all(&game);
    }
}
