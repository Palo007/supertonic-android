#[derive(Debug, Clone, Copy)]
pub enum SocClass {
    Flagship,    // SD 8 Gen 2/3, Dimensity 9200+
    HighEnd,     // SD 7+ Gen 2, Dimensity 8200
    MidRange,    // SD 695, Dimensity 700
    LowEnd,      // SD 680, entry-level
}

/// Classifies the SoC by the highest core clock and the core count; MidRange when sysfs is unreadable.
pub fn soc_class() -> SocClass {
    let freqs: Vec<u64> = (0..16)
        .filter_map(|cpu| {
            let path = format!("/sys/devices/system/cpu/cpu{}/cpufreq/cpuinfo_max_freq", cpu);
            std::fs::read_to_string(path).ok()?.trim().parse().ok()
        })
        .collect();

    let Some(&max_freq) = freqs.iter().max() else {
        log::warn!("Could not detect CPU topology, using fallback");
        return SocClass::MidRange;
    };

    let soc_class = classify_soc(max_freq, freqs.len());
    log::info!("Detected SoC class: {:?}, max freq: {} MHz, cores: {}",
        soc_class, max_freq / 1000, freqs.len());
    soc_class
}

fn classify_soc(max_freq: u64, num_cores: usize) -> SocClass {
    // Flagship: Prime core > 3.0 GHz, 8+ cores
    if max_freq > 3_000_000 && num_cores >= 8 {
        SocClass::Flagship
    }
    // High-end: Max freq > 2.5 GHz, 8 cores
    else if max_freq > 2_500_000 && num_cores >= 8 {
        SocClass::HighEnd
    }
    // Mid-range: Max freq > 2.0 GHz
    else if max_freq > 2_000_000 {
        SocClass::MidRange
    }
    // Low-end: Everything else
    else {
        SocClass::LowEnd
    }
}
