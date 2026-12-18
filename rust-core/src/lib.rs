#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Loader { Vanilla, Fabric, Forge, NeoForge, Paper }

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ServerProfile {
    pub name: String,
    pub minecraft_version: String,
    pub loader: Loader,
    pub port: u16,
    pub jar_path: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ServerState { Stopped, Starting, Running, Stopping, Failed }

impl ServerProfile {
    pub fn validate(&self) -> Result<(), &'static str> {
        if self.name.trim().is_empty() { return Err("server name cannot be empty"); }
        if self.minecraft_version.trim().is_empty() { return Err("Minecraft version cannot be empty"); }
        if self.port == 0 { return Err("port must be between 1 and 65535"); }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn valid_profile_passes() {
        let p = ServerProfile { name: "Test".into(), minecraft_version: "1.20.1".into(),
            loader: Loader::Vanilla, port: 25565, jar_path: None };
        assert_eq!(p.validate(), Ok(()));
    }
    #[test]
    fn blank_name_fails() {
        let p = ServerProfile { name: "".into(), minecraft_version: "1.20.1".into(),
            loader: Loader::Vanilla, port: 25565, jar_path: None };
        assert_eq!(p.validate(), Err("server name cannot be empty"));
    }
}
