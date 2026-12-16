//! Opening a mod's 7z or RAR archive into a folder of its own, for ExaltDS's mod import (SevenZip.java).
//! The archive is untrusted: names are checked so nothing lands outside the folder, links are
//! refused, and the total size and the number of files are bounded as they are written (the sizes
//! an archive declares are not believed).

use std::io::Write;
use std::path::{Component, Path, PathBuf};

use sevenz_rust2::{ArchiveReader, Error, Password};

/// the attribute 7-Zip sets for a Unix mode kept in the high 16 bits
const UNIX_EXTENSION: u32 = 0x8000;
const WINDOWS_REPARSE_POINT: u32 = 0x400;
const UNIX_TYPE_MASK: u32 = 0o170000;
const UNIX_SYMLINK: u32 = 0o120000;
const UNIX_REGULAR: u32 = 0o100000;
/// the most folders a name may nest, as ImportPlan.MAX_DEPTH allows the import that reads the folder
const MAX_DEPTH: usize = 64;

fn refuse(text: String) -> Error {
    std::io::Error::other(text).into()
}

/// where a file of the archive goes below folder, or why it can't.
fn target(folder: &Path, name: &str) -> Result<PathBuf, String> {
    let mut path = folder.to_path_buf();
    let mut depth = 0;
    // 7z paths use '/'; a '\' is taken as a separator too, as Windows tools write them
    for part in name.split(['/', '\\']) {
        if part.is_empty() || part == "." {
            continue;
        }
        depth += 1;
        if depth > MAX_DEPTH + 1 {
            return Err(format!("The archive's folders nest more than {MAX_DEPTH} deep: {name}"));
        }
        let component = Path::new(part);
        let plain = component.components().count() == 1 && matches!(component.components().next(), Some(Component::Normal(_)));
        if !plain || part.contains(['\0', ':']) {
            return Err(format!("The archive has a file name that is not allowed: {name}"));
        }
        path.push(part);
    }
    if path == folder {
        return Err(format!("The archive has an empty file name: {name}"));
    }
    Ok(path)
}

/// the kind of file an entry's attributes say it is: Ok when it is a plain file or folder.
fn plain(name: &str, attributes: u32) -> Result<(), String> {
    let mode = attributes >> 16;
    let link = attributes & WINDOWS_REPARSE_POINT != 0
        || (attributes & UNIX_EXTENSION != 0 && mode & UNIX_TYPE_MASK == UNIX_SYMLINK);
    let other = attributes & UNIX_EXTENSION != 0 && !matches!(mode & UNIX_TYPE_MASK, 0 | UNIX_REGULAR | 0o040000);
    if link || other {
        return Err(format!("The archive has a link or special file, which is not imported: {name}"));
    }
    Ok(())
}

/// how many of dir and the folders above it, up to folder, don't exist yet: those making dir would create.
fn missing_folders(folder: &Path, dir: &Path) -> usize {
    dir.ancestors().take_while(|at| *at != folder && !at.exists()).count()
}

/// unpacks the 7z archive into folder (which exists), at most max_bytes of files and max_files
/// files and folders.
pub fn extract(archive: &Path, folder: &Path, max_bytes: u64, max_files: usize) -> Result<(), String> {
    let mut reader = ArchiveReader::open(archive, Password::empty()).map_err(|e| format!("This 7z archive can't be read: {e}"))?;
    let (mut entries, mut written) = (0usize, 0u64);
    reader
        .for_each_entries(|entry, data| {
            if entry.is_anti_item() {
                return Ok(true);
            }
            plain(entry.name(), entry.windows_attributes()).map_err(refuse)?;
            let path = target(folder, entry.name()).map_err(refuse)?;
            // folders count too, those a name only implies included, before any is made: an archive of
            // empty or deeply nested folders is bounded like one of files
            entries += 1 + path.parent().map_or(0, |parent| missing_folders(folder, parent));
            if entries > max_files {
                return Err(refuse(format!("The archive has more than {max_files} files and folders.")));
            }
            if entry.is_directory() {
                std::fs::create_dir_all(&path)?;
                return Ok(true);
            }
            if let Some(parent) = path.parent() {
                std::fs::create_dir_all(parent)?;
            }
            let mut out = std::fs::File::create(&path)?;
            let mut buffer = vec![0u8; 1 << 16];
            loop {
                let n = data.read(&mut buffer)?;
                if n == 0 {
                    break;
                }
                written += n as u64;
                if written > max_bytes {
                    return Err(refuse(format!("The archive unpacks to more than {} MB.", max_bytes >> 20)));
                }
                out.write_all(&buffer[..n])?;
            }
            Ok(true)
        })
        .map_err(|e| e.to_string())
}

/// "Rar!", 0x1A, 0x07: how a RAR archive of either format (RAR 4, RAR 5) begins.
const RAR_SIGNATURE: &[u8] = b"Rar!\x1a\x07";

fn is_rar(archive: &Path) -> bool {
    use std::io::Read;
    let mut head = [0u8; 6];
    std::fs::File::open(archive).and_then(|mut file| file.read_exact(&mut head)).is_ok() && head == RAR_SIGNATURE
}

/// what a RAR archive that can't be read means for the player.
fn rar_problem(error: rar_reader::Error) -> String {
    use rar_reader::{Error as E, LimitKind, Unsupported as U};
    let elsewhere = "Unpack it on a computer and import its folder instead.";
    match error {
        E::Unsupported(U::EncryptedData | U::EncryptedHeaders) => format!("This RAR archive needs a password, which is not supported. {elsewhere}"),
        E::Unsupported(U::Rar4Solid) => format!("This is a solid RAR 4 archive, which can't be unpacked here. {elsewhere}"),
        E::Unsupported(U::Rar5Version(_) | U::Dictionary) => format!("This RAR archive was made with RAR 7's newer compression, which can't be unpacked here. {elsewhere}"),
        E::Unsupported(what) => format!("This RAR archive uses something that can't be unpacked here ({what:?}). {elsewhere}"),
        E::MissingVolume(_) | E::NotFirstVolume | E::WrongVolume { .. } => format!("This RAR archive is one part of several, which is not supported. {elsewhere}"),
        E::Limit(LimitKind::Memory) => format!("This RAR archive needs more memory to unpack than is allowed here. {elsewhere}"),
        E::Limit(_) => "The archive unpacks to more than is allowed.".to_owned(),
        E::ChecksumMismatch | E::Corrupt(_) | E::Truncated => "This RAR archive is damaged. Download it again.".to_owned(),
        other => format!("This RAR archive can't be read: {other}"),
    }
}

/// unpacks the RAR archive into folder, bounded as extract bounds a 7z. Links are refused like a 7z's.
pub fn extract_rar(archive: &Path, folder: &Path, max_bytes: u64, max_files: usize) -> Result<(), String> {
    let mut limits = rar_reader::Limits::default();
    limits.max_entry_size = max_bytes;
    limits.max_total_size = max_bytes;
    limits.max_entries = u32::try_from(max_files).unwrap_or(u32::MAX);
    // one file, as it was downloaded or picked: an archive in several parts is told apart, not looked for
    let file = std::fs::File::open(archive).map_err(|e| format!("This RAR archive can't be read: {e}"))?;
    let mut reader = rar_reader::Archive::with_limits(std::io::BufReader::new(file), limits).map_err(|e| match e {
        rar_reader::Error::Limit(rar_reader::LimitKind::Entries) => format!("The archive has more than {max_files} files and folders."),
        other => rar_problem(other),
    })?;
    let (mut entries, mut written) = (0usize, 0u64);
    for index in 0..reader.entries().len() {
        let entry = &reader.entries()[index];
        let name = entry.name.clone();
        if entry.is_link() {
            return Err(format!("The archive has a link or special file, which is not imported: {name}"));
        }
        // the crate's own check first (it knows Windows' reserved names too), then where it goes below folder
        let checked = entry.sanitized_path().map_err(|_| format!("The archive has a file name that is not allowed: {name}"))?;
        let path = target(folder, &checked)?;
        entries += 1 + path.parent().map_or(0, |parent| missing_folders(folder, parent));
        if entries > max_files {
            return Err(format!("The archive has more than {max_files} files and folders."));
        }
        if entry.is_dir() {
            std::fs::create_dir_all(&path).map_err(|e| e.to_string())?;
            continue;
        }
        if !entry.is_file() {
            continue;
        }
        if written.saturating_add(entry.size) > max_bytes {
            return Err(format!("The archive unpacks to more than {} MB.", max_bytes >> 20));
        }
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let mut out = std::io::BufWriter::new(std::fs::File::create(&path).map_err(|e| e.to_string())?);
        written += reader.extract(index, &mut out).map_err(rar_problem)?;
        out.flush().map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// unpacks a mod's archive, a 7z or a RAR by how it begins.
pub fn extract_any(archive: &Path, folder: &Path, max_bytes: u64, max_files: usize) -> Result<(), String> {
    if is_rar(archive) {
        extract_rar(archive, folder, max_bytes, max_files)
    } else {
        extract(archive, folder, max_bytes, max_files)
    }
}

#[cfg(target_os = "android")]
mod jni_bridge {
    use jni::objects::{JClass, JString};
    use jni::sys::{jint, jlong, jstring};
    use jni::JNIEnv;
    use std::path::PathBuf;

    /// Null when the archive was unpacked, else what went wrong.
    #[no_mangle]
    pub extern "system" fn Java_io_github_zakuro_android_SevenZip_nativeExtract<'a>(
        mut env: JNIEnv<'a>,
        _: JClass<'a>,
        archive: JString<'a>,
        folder: JString<'a>,
        max_bytes: jlong,
        max_files: jint,
    ) -> jstring {
        let text = |env: &mut JNIEnv<'a>, s: &JString<'a>| env.get_string(s).map(String::from).unwrap_or_default();
        let (archive, folder) = (PathBuf::from(text(&mut env, &archive)), PathBuf::from(text(&mut env, &folder)));
        let result = std::panic::catch_unwind(|| super::extract_any(&archive, &folder, max_bytes.max(0) as u64, max_files.max(0) as usize))
            .unwrap_or_else(|_| Err("Unpacking the archive failed unexpectedly.".to_owned()));
        match result {
            Ok(()) => std::ptr::null_mut(),
            Err(error) => env.new_string(error).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_stay_below_the_folder() {
        let folder = Path::new("/out");
        assert_eq!(target(folder, "a/b.txt").unwrap(), Path::new("/out/a/b.txt"));
        assert_eq!(target(folder, "a\\b.txt").unwrap(), Path::new("/out/a/b.txt"));
        assert_eq!(target(folder, "./a//b").unwrap(), Path::new("/out/a/b"));
        // a leading slash is no way out of the folder: the name is taken as relative
        assert_eq!(target(folder, "/etc/passwd").unwrap(), Path::new("/out/etc/passwd"));
        for bad in ["../x", "a/../../x", "C:/x", "a/b:c", "a/..\\x", "", "/", "a/\0"] {
            assert!(target(folder, bad).is_err(), "{bad:?} was allowed");
        }
        // a file in MAX_DEPTH nested folders is as deep as a name may go
        let deep = |folders: usize| format!("{}f", "d/".repeat(folders));
        assert!(target(folder, &deep(MAX_DEPTH)).is_ok());
        assert!(target(folder, &deep(MAX_DEPTH + 1)).unwrap_err().contains("nest more than"));
    }

    #[test]
    fn implied_folders_are_counted() {
        let folder = std::env::temp_dir().join(format!("zakuro-7z-count-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&folder);
        std::fs::create_dir_all(folder.join("a")).unwrap();
        assert_eq!(missing_folders(&folder, &folder), 0);
        assert_eq!(missing_folders(&folder, &folder.join("a")), 0);
        assert_eq!(missing_folders(&folder, &folder.join("a/b/c")), 2);
        assert_eq!(missing_folders(&folder, &folder.join("x/y/z")), 3);
        std::fs::remove_dir_all(&folder).unwrap();
    }

    #[test]
    fn links_and_special_files_are_refused() {
        assert!(plain("a", 0x20).is_ok());
        assert!(plain("a", UNIX_EXTENSION | (UNIX_REGULAR | 0o644) << 16).is_ok());
        assert!(plain("a", UNIX_EXTENSION | (UNIX_SYMLINK | 0o777) << 16).is_err());
        assert!(plain("a", WINDOWS_REPARSE_POINT).is_err());
        assert!(plain("a", UNIX_EXTENSION | (0o060000 | 0o644) << 16).is_err());
    }

    #[test]
    fn real_archives_unpack_and_a_bound_stops_a_bomb() {
        let mods = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../../mods/awakening_qol_patches_100.7z");
        if !mods.is_file() {
            return; // the player's mods are not in the repository
        }
        let folder = std::env::temp_dir().join(format!("zakuro-7z-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&folder);
        std::fs::create_dir_all(&folder).unwrap();
        extract(&mods, &folder, 1 << 30, 1000).unwrap();
        assert!(folder.join("mods/00040000000A0500/ips/voice_select.ips").is_file());
        assert!(extract(&mods, &folder, 1 << 30, 5).unwrap_err().contains("more than 5 files and folders"));
        assert!(extract(&mods, &folder, 1000, 1000).unwrap_err().contains("unpacks to more than"));
        std::fs::remove_dir_all(&folder).unwrap();
    }

    /// the RAR archives of the rar-reader crate's own tests (libarchive's), when its source is beside the build
    fn rar_fixture(name: &str) -> Option<PathBuf> {
        let dir = std::env::var_os("RAR_FIXTURES")?;
        let path = Path::new(&dir).join(name);
        path.is_file().then_some(path)
    }

    #[test]
    fn rar_archives_unpack_within_the_bounds() {
        let Some(archive) = rar_fixture("test_read_format_rar5_multiple_files.rar") else {
            return;
        };
        assert!(is_rar(&archive));
        let folder = std::env::temp_dir().join(format!("zakuro-rar-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&folder);
        std::fs::create_dir_all(&folder).unwrap();
        extract_any(&archive, &folder, 1 << 30, 1000).unwrap();
        let files = std::fs::read_dir(&folder).unwrap().count();
        assert!(files >= 2, "{files} files");
        assert!(extract_any(&archive, &folder, 1 << 30, 1).unwrap_err().contains("more than 1 files and folders"));
        assert!(extract_any(&archive, &folder, 10, 1000).unwrap_err().contains("unpacks to more than"));
        std::fs::remove_dir_all(&folder).unwrap();
    }

    #[test]
    fn rar_archives_that_cannot_be_unpacked_say_why() {
        let folder = std::env::temp_dir().join(format!("zakuro-rar-why-{}", std::process::id()));
        for (name, says) in [
            ("test_read_format_rar5_encrypted.rar", "needs a password"),
            ("test_read_format_rar5_encrypted_filenames.rar", "needs a password"),
            ("test_read_format_rar4_encrypted.rar", "needs a password"),
            ("test_read_format_rar5_multiarchive.part01.rar", "one part of several"),
            ("test_read_format_rar5_multiarchive.part02.rar", "one part of several"),
            ("test_read_format_rar5_bad_tables.rar", "damaged"),
        ] {
            let Some(archive) = rar_fixture(name) else {
                return;
            };
            let _ = std::fs::remove_dir_all(&folder);
            std::fs::create_dir_all(&folder).unwrap();
            let problem = extract_any(&archive, &folder, 1 << 30, 1000).unwrap_err();
            assert!(problem.contains(says), "{name}: {problem}");
        }
        // every archive of the set, the damaged ones too: unpacked or refused, never a panic, nothing outside the folder
        let dir = std::env::var_os("RAR_FIXTURES").unwrap();
        let (mut unpacked, mut refused) = (0, 0);
        for file in std::fs::read_dir(dir).unwrap().flatten() {
            if file.path().extension().is_none_or(|e| e != "rar") {
                continue;
            }
            let _ = std::fs::remove_dir_all(&folder);
            std::fs::create_dir_all(&folder).unwrap();
            match extract_any(&file.path(), &folder, 1 << 30, 100_000) {
                Ok(()) => unpacked += 1,
                Err(why) => {
                    println!("{}: {why}", file.file_name().to_string_lossy());
                    refused += 1;
                }
            }
        }
        println!("rar fixtures: {unpacked} unpacked, {refused} refused");
        assert!(unpacked >= 20, "{unpacked} unpacked, {refused} refused");
        let _ = std::fs::remove_dir_all(&folder);
    }

    #[test]
    fn a_file_that_is_not_rar_goes_to_the_7z_reader() {
        let file = std::env::temp_dir().join(format!("zakuro-not-rar-{}", std::process::id()));
        std::fs::write(&file, b"Rar? no").unwrap();
        assert!(!is_rar(&file));
        assert!(extract_any(&file, &std::env::temp_dir(), 1, 1).unwrap_err().contains("7z archive can't be read"));
        std::fs::remove_file(&file).unwrap();
    }
}
