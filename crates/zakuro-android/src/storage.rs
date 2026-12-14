use std::{
    fs::{self, File},
    io::{Read, Write},
    path::{Path, PathBuf},
};

/// `data/states/<PROGRAM_ID>/<slot>.state`; slot 0 is the quick state.
pub fn state_path(data: &Path, program_id: u64, slot: u8) -> PathBuf {
    data.join("states")
        .join(format!("{program_id:016X}"))
        .join(format!("{slot}.state"))
}

/// A failed save leaves the previous slot untouched.
pub fn save(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = path.parent().ok_or("state path has no parent")?;
    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    let temporary = path.with_extension("tmp");
    let result = (|| {
        let mut file = File::create(&temporary)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        drop(file);
        fs::rename(&temporary, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(&temporary);
    }
    result.map_err(|e| format!("Could not save state: {e}"))
}
/// `save` for a state slot, with the picture of it the app left as `<slot>.new.jpg`. The quick
/// slot is written over without asking, so `keep_previous` moves what it held to
/// `<slot>.previous.state` for the player to go back to. The app knows these names too (StateFiles).
pub fn save_state(path: &Path, bytes: &[u8], keep_previous: bool) -> Result<(), String> {
    let fresh = path.with_extension("new.state");
    save(&fresh, bytes)?;
    let previous = path.with_extension("previous.state");
    let kept = keep_previous && path.exists();
    if kept {
        fs::rename(path, &previous).map_err(|e| format!("Could not keep the last state: {e}"))?;
        move_picture(&path.with_extension("jpg"), &previous.with_extension("jpg"));
    }
    if let Err(error) = fs::rename(&fresh, path) {
        if kept {
            let _ = fs::rename(&previous, path);
        }
        return Err(format!("Could not save state: {error}"));
    }
    move_picture(&path.with_extension("new.jpg"), &path.with_extension("jpg"));
    Ok(())
}

/// A picture goes where its state went, and a state without one must not keep another's. Only a
/// picture, so a failure is logged and the save stands.
fn move_picture(from: &Path, to: &Path) {
    let moved = match fs::rename(from, to) {
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => fs::remove_file(to),
        other => other,
    };
    if let Err(error) = moved {
        if error.kind() != std::io::ErrorKind::NotFound {
            log::warn!("the picture {} was not moved to {}: {error}", from.display(), to.display());
        }
    }
}
pub fn load(path: &Path) -> Result<Vec<u8>, String> {
    const LIMIT: u64 = 512 * 1024 * 1024;
    let file = File::open(path).map_err(|e| format!("Could not open saved state: {e}"))?;
    if file.metadata().map_err(|e| e.to_string())?.len() > LIMIT {
        return Err("Saved state is too large".into());
    }
    let mut bytes = Vec::new();
    file.take(LIMIT + 1)
        .read_to_end(&mut bytes)
        .map_err(|e| e.to_string())?;
    if bytes.len() as u64 > LIMIT {
        return Err("Saved state grew while being read".into());
    }
    Ok(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn slot_zero_keeps_the_quick_state_path() {
        let data = Path::new("data");
        let id = 0x00040000001B5100;
        assert_eq!(
            state_path(data, id, 0),
            data.join("states").join("00040000001B5100").join("0.state")
        );
        assert_eq!(state_path(data, id, 7).file_name().unwrap(), "7.state");
    }
    #[test]
    fn a_quick_save_keeps_the_one_it_replaced_with_its_picture() {
        let root = std::env::temp_dir().join(format!("zakuro-quick-{}", std::process::id()));
        let path = root.join("0.state");
        let picture = |name: &str| fs::read(root.join(name)).ok();
        save_state(&path, b"first", true).unwrap();
        assert!(!root.join("0.previous.state").exists());
        fs::write(root.join("0.new.jpg"), b"one").unwrap();
        save_state(&path, b"second", true).unwrap();
        assert_eq!(load(&root.join("0.previous.state")).unwrap(), b"first");
        assert_eq!(picture("0.jpg"), Some(b"one".to_vec()));
        // no picture this time: the state must not show the last one's
        save_state(&path, b"third", true).unwrap();
        assert_eq!(load(&path).unwrap(), b"third");
        assert_eq!(picture("0.jpg"), None);
        assert_eq!(picture("0.previous.jpg"), Some(b"one".to_vec()));
        // a numbered slot asks before it is written over, and keeps no copy
        let slot = root.join("3.state");
        save_state(&slot, b"a", false).unwrap();
        save_state(&slot, b"b", false).unwrap();
        assert!(!root.join("3.previous.state").exists());
        fs::remove_dir_all(root).unwrap();
    }
    #[test]
    fn replaces_a_slot_and_preserves_it_when_parent_is_unwritable() {
        let root = std::env::temp_dir().join(format!(
            "zakuro-state-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let path = root.join("slot.zs");
        save(&path, b"old").unwrap();
        save(&path, b"new").unwrap();
        assert_eq!(load(&path).unwrap(), b"new");
        assert!(save(&path.join("invalid-child"), b"bad").is_err());
        assert_eq!(load(&path).unwrap(), b"new");
        fs::remove_file(path).unwrap();
        fs::remove_dir(root).unwrap();
    }
}
