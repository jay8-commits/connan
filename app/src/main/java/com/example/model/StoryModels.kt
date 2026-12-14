package com.example.model

import android.graphics.Bitmap
import android.net.Uri

enum class CameraMotion {
    WHIP_PAN_LEFT,
    WHIP_PAN_RIGHT,
    PAN_LEFT,
    PAN_RIGHT,
    TRACKING_FOLLOW,
    IMPACT_SHAKE,
    ZOOM_IN,
    ZOOM_OUT,
    SHAKE,
    STATIC;

    companion object {
        fun fromRaw(raw: String?): CameraMotion {
            val clean = raw?.trim()?.uppercase() ?: return STATIC
            return entries.firstOrNull { it.name == clean } ?: STATIC
        }
    }
}

enum class MouthShape {
    CLOSED_M,
    SMILE_TEETH,
    ROUND_O,
    OPEN_WIDE
}

enum class ActorRole {
    NARRATOR,
    RICH_MAN,
    POOR_MAN,
    CHICKEN_MENTOR,
    HERO;

    companion object {
        fun fromRaw(raw: String?): ActorRole {
            val clean = raw?.trim()?.uppercase() ?: return NARRATOR
            return entries.firstOrNull { it.name == clean } ?: NARRATOR
        }
    }
}

enum class ActorAction {
    WALK_IN,
    TALK_BOUNCE,
    THUMBS_UP,
    POINT_STICK,
    SURPRISED_JUMP,
    CRY_SHAKE;

    companion object {
        fun fromRaw(raw: String?): ActorAction {
            val clean = raw?.trim()?.uppercase() ?: return TALK_BOUNCE
            return entries.firstOrNull { it.name == clean } ?: TALK_BOUNCE
        }
    }
}

enum class WorldFx {
    NONE,
    COIN_RAIN,
    FIRE_SPARKS,
    CHALKBOARD_DRAW;

    companion object {
        fun fromRaw(raw: String?): WorldFx {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return entries.firstOrNull { it.name == clean } ?: NONE
        }
    }
}

enum class StatusPill {
    NONE,
    GOAL,
    PROBLEM,
    FIX,
    SECRET;

    companion object {
        fun fromRaw(raw: String?): StatusPill {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return entries.firstOrNull { it.name == clean } ?: NONE
        }
    }
}

enum class HudWidget {
    NONE,
    PROGRESS_GAUGE,
    WAVEFORM_GRAPH,
    ANIMATED_CHECKLIST;

    companion object {
        fun fromRaw(raw: String?): HudWidget {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return entries.firstOrNull { it.name == clean } ?: NONE
        }
    }
}

enum class ProductionMode(
    val title: String,
    val subtitle: String,
    val badge: String
) {
    FULL_AI_STORY(
        title = "Direct Story",
        subtitle = "Script, 2.5D stage, animated puppets & voiceover",
        badge = "DIRECT"
    ),
    CLIP_AUTO_EDITOR(
        title = "Clip + Auto-HUD",
        subtitle = "Import .mp4/.jpg/.png clips + auto voiceover, pills & HUD",
        badge = "AUTO-HUD"
    ),
    CROSS_SECTION_EXPLAINER(
        title = "2D Cutaway",
        subtitle = "Kurzgesagt cross-sections, pipes, fans & energy flow",
        badge = "CUTAWAY"
    );

    companion object {
        fun fromRaw(raw: String?): ProductionMode {
            val clean = raw?.trim()?.uppercase() ?: return FULL_AI_STORY
            return entries.firstOrNull { it.name == clean } ?: FULL_AI_STORY
        }
    }
}

enum class ScriptSourceMode(
    val title: String,
    val shortLabel: String,
    val badge: String
) {
    DIRECT_SCRIPT(
        title = "Direct Script",
        shortLabel = "Direct Script",
        badge = "Offline Engine + ElevenLabs"
    );

    companion object {
        fun fromRaw(raw: String?): ScriptSourceMode = DIRECT_SCRIPT
    }
}

enum class VideoAspectRatio(
    val ratioKey: String,
    val width: Int,
    val height: Int,
    val shortLabel: String,
    val label: String
) {
    PORTRAIT_9_16(
        ratioKey = "9:16",
        width = 1080,
        height = 1920,
        shortLabel = "9:16 Vertical",
        label = "9:16 (1080x1920 — Shorts / Reels)"
    ),
    LANDSCAPE_16_9(
        ratioKey = "16:9",
        width = 1920,
        height = 1080,
        shortLabel = "16:9 Widescreen",
        label = "16:9 (1920x1080 — YouTube Widescreen)"
    ),
    CLASSIC_4_3(
        ratioKey = "4:3",
        width = 1440,
        height = 1080,
        shortLabel = "4:3 Classic",
        label = "4:3 (1440x1080 — Classic)"
    ),
    PORTRAIT_3_4(
        ratioKey = "3:4",
        width = 1080,
        height = 1440,
        shortLabel = "3:4 Portrait",
        label = "3:4 (1080x1440 — Social Portrait)"
    );

    companion object {
        fun fromRaw(raw: String?): VideoAspectRatio {
            val clean = raw?.trim()?.uppercase() ?: return PORTRAIT_9_16
            if (clean == "4X3") return CLASSIC_4_3
            if (clean == "3X4") return PORTRAIT_3_4
            return entries.firstOrNull {
                it.name == clean || it.ratioKey.equals(clean, ignoreCase = true)
            } ?: PORTRAIT_9_16
        }
    }
}

enum class ShotFraming {
    AUTO,
    WIDE_FULL_BODY,
    MEDIUM_WAIST_UP,
    CLOSE_UP_FACE,
    RULE_OF_THIRDS_LEFT,
    RULE_OF_THIRDS_RIGHT;

    companion object {
        fun fromRaw(raw: String?): ShotFraming {
            val clean = raw?.trim()?.uppercase() ?: return AUTO
            return entries.firstOrNull { it.name == clean } ?: AUTO
        }
    }
}

enum class CharacterPose {
    AUTO,
    WALK_ACROSS_LEFT_TO_RIGHT,
    THREE_QUARTER_EXPLAIN,
    SIT_SLUMPED,
    SHOCK_AIRBORNE_RECOIL,
    POINT_AND_GESTURE,
    CELEBRATE_JUMP,
    TWO_CHARACTER_CONVERSATION;

    companion object {
        fun fromRaw(raw: String?): CharacterPose {
            val clean = raw?.trim()?.uppercase() ?: return AUTO
            return entries.firstOrNull { it.name == clean } ?: AUTO
        }
    }
}

enum class HandProp {
    NONE,
    POINTER_STICK,
    MONEY_BAG,
    PHONE_SCREEN,
    COFFEE_CUP,
    BASKET_GOODS,
    BOOK_NOTEBOOK,
    TOOL_WRENCH,
    MAGNIFYING_GLASS,
    LIGHTBULB;

    companion object {
        fun fromRaw(raw: String?): HandProp {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return when (clean) {
                "EGG_BASKET" -> BASKET_GOODS
                "WALLET_CASH", "WALLET", "CASH" -> MONEY_BAG
                "DOCUMENT_PAPER", "DOCUMENT", "PAPER" -> BOOK_NOTEBOOK
                "PHONE", "SMARTPHONE" -> PHONE_SCREEN
                else -> entries.firstOrNull { it.name == clean } ?: NONE
            }
        }
    }
}

enum class ShotType {
    AUTO,
    WIDE_STAGE,
    MEDIUM_WAIST_UP,
    CLOSE_UP_REACTION,
    TRACKING_FOLLOW,
    WHIP_CUT;

    companion object {
        fun fromRaw(raw: String?): ShotType {
            val clean = raw?.trim()?.uppercase() ?: return AUTO
            return entries.firstOrNull { it.name == clean } ?: AUTO
        }
    }
}

enum class ActorExpression {
    HAPPY_TALK,
    ANGRY_EVIL,
    PANIC_SWEAT_FIRE,
    SHOCKED_WIDE_EYES,
    TONGUE_STING,
    SLEEPING_ZZZ;

    companion object {
        fun fromRaw(raw: String?): ActorExpression {
            val clean = raw?.trim()?.uppercase() ?: return HAPPY_TALK
            return entries.firstOrNull { it.name == clean } ?: HAPPY_TALK
        }
    }
}

enum class ActorHeadgear {
    NONE,
    CHEF_HAT,
    HARD_HAT,
    CROWN;

    companion object {
        fun fromRaw(raw: String?): ActorHeadgear {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return entries.firstOrNull { it.name == clean } ?: NONE
        }
    }
}

enum class MetaphorVisual {
    NONE,
    CHOMP_CHAIN,
    TISSUE_CROSS_SECTION,
    TIME_LAPSE_CLOCK,
    BOILING_POT_PROCESS,
    SUNBURST_SPOTLIGHT,
    CRACKING_EGG_CHICK,
    GROWING_MONEY_TREE,
    BRAIN_BATTERY_DRAIN,
    SCALE_BALANCE_COMPARE,
    ROCKET_GROWTH_CHART,
    LOCK_AND_KEY_SECRET,
    SHIELD_BLOCKING_ARROWS,
    DOMINO_CHAIN_REACTION;

    companion object {
        fun fromRaw(raw: String?): MetaphorVisual {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return entries.firstOrNull { it.name == clean } ?: NONE
        }
    }
}

enum class EnvironmentTheme {
    BRIGHT_MORNING_KITCHEN,
    SUNNY_MARKET_STREET,
    MODERN_OFFICE_DESK,
    COZY_BEDROOM_MIDNIGHT,
    CLASSROOM_CHALKBOARD,
    BANK_VAULT_FINANCE,
    SUNNY_PARK_NATURE,
    SCIENCE_LAB_INTERIOR,
    HOSPITAL_CLINIC,
    ABSTRACT_STUDIO_GRADIENT,
    DRAMATIC_SUNSET_CITY;

    companion object {
        fun fromRaw(raw: String?): EnvironmentTheme? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return when (clean) {
                "MODERN_OFFICE" -> MODERN_OFFICE_DESK
                "COZY_BEDROOM_NIGHT" -> COZY_BEDROOM_MIDNIGHT
                "CLASSROOM" -> CLASSROOM_CHALKBOARD
                "FINANCE_VAULT" -> BANK_VAULT_FINANCE
                "SUNNY_PARK" -> SUNNY_PARK_NATURE
                "ABSTRACT_SUNBURST" -> ABSTRACT_STUDIO_GRADIENT
                else -> entries.firstOrNull { it.name == clean }
            }
        }
    }
}

enum class CharacterGender {
    MALE,
    FEMALE;

    companion object {
        fun fromRaw(raw: String?): CharacterGender? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return entries.firstOrNull { it.name == clean }
        }
    }
}

enum class CharacterAge {
    CHILD,
    YOUNG_ADULT,
    MIDDLE_AGED,
    ELDERLY;

    companion object {
        fun fromRaw(raw: String?): CharacterAge? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return when (clean) {
                "TEEN" -> CHILD
                "YOUNG" -> YOUNG_ADULT
                "ADULT" -> MIDDLE_AGED
                else -> entries.firstOrNull { it.name == clean }
            }
        }
    }
}

enum class CharacterOutfit {
    CASUAL_TSHIRT,
    MARKET_APRON,
    OFFICE_SUIT,
    STUDENT_UNIFORM,
    MEDICAL_SCRUBS,
    HOODIE,
    WORK_UNIFORM;

    companion object {
        fun fromRaw(raw: String?): CharacterOutfit? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return entries.firstOrNull { it.name == clean }
        }
    }
}

enum class FlowDirection {
    UP,
    DOWN,
    LEFT_TO_RIGHT,
    RADIAL_BURST;

    companion object {
        fun fromRaw(raw: String?): FlowDirection {
            val clean = raw?.trim()?.uppercase() ?: return LEFT_TO_RIGHT
            return entries.firstOrNull { it.name == clean } ?: LEFT_TO_RIGHT
        }
    }
}

enum class DynamicDiagramType {
    NONE,
    BEFORE_AFTER_SPLIT,
    STEP_FLOW_ARROWS,
    METER_GAUGE_SHIFT,
    SCALE_WEIGH_OFF,
    SUNBURST_HERO_CALLOUT;

    companion object {
        fun fromRaw(raw: String?): DynamicDiagramType {
            val clean = raw?.trim()?.uppercase() ?: return NONE
            return entries.firstOrNull { it.name == clean } ?: NONE
        }
    }
}

enum class CutawaySubject {
    BRAIN_NEURON_SIGNAL,
    SKIN_WOUND_HEALING,
    TOOTH_ENAMEL_DECAY,
    HEART_ARTERY_FLOW,
    BATTERY_CIRCUIT_CHARGE,
    SOIL_ROOT_GROWTH;

    companion object {
        fun fromRaw(raw: String?): CutawaySubject? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return entries.firstOrNull { it.name == clean }
        }
    }
}

enum class CutawayStage {
    SURFACE_ZOOM_IN,
    CROSS_SECTION_DAMAGE,
    IMMUNE_CLEANUP,
    STRAND_AND_VESSEL_REBUILD,
    CELL_MIGRATION_CLOSE,
    SURFACE_HEALED_ZOOM_OUT;

    companion object {
        fun fromRaw(raw: String?): CutawayStage? {
            val clean = raw?.trim()?.uppercase() ?: return null
            return entries.firstOrNull { it.name == clean }
        }
    }
}

enum class LightingState {
    AUTO,
    SUNNY,
    NIGHT,
    RAIN_STORM;

    companion object {
        fun fromRaw(raw: String?): LightingState {
            val clean = raw?.trim()?.uppercase() ?: return AUTO
            return when (clean) {
                "DAY", "DAYLIGHT", "BRIGHT" -> SUNNY
                "DARK", "MIDNIGHT", "EVENING" -> NIGHT
                "RAIN", "STORM", "RAINY", "THUNDERSTORM" -> RAIN_STORM
                else -> entries.firstOrNull { it.name == clean } ?: AUTO
            }
        }
    }
}

enum class StoryNiche(
    val nicheKey: String,
    val displayName: String,
    val subtitle: String,
    val seriesBadge: String
) {
    SA_BAYANG_ITO(
        nicheKey = "sa_bayang_ito",
        displayName = "\"Sa Bayang Ito...\" - Emotional/Folklore Story",
        subtitle = "Cinematic Pinoy folklore, town drama & emotional twists",
        seriesBadge = "SA BAYANG ITO..."
    ),
    MATALINONG_DAGA(
        nicheKey = "matalinong_daga",
        displayName = "\"Matalinong Daga\" - Stoic/Psychology Dual-Voice",
        subtitle = "Rat & Cat sharp banter, street wisdom & psychology",
        seriesBadge = "MATALINONG DAGA"
    ),
    ZACK_EXPLAINER(
        nicheKey = "zack_explainer",
        displayName = "\"Zack D. Films Style\" - Science/Body Cutaway Explainer",
        subtitle = "Micro-anatomy, organs, nerve sparks & viral facts",
        seriesBadge = "SCIENCE CUTAWAY"
    );

    companion object {
        fun fromRaw(raw: String?): StoryNiche {
            val clean = raw?.trim()?.lowercase() ?: return SA_BAYANG_ITO
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.nicheKey == clean
            } ?: SA_BAYANG_ITO
        }
    }
}

data class StudioCameraSpec(
    val preset: String = "push_in",
    val zoom: Float = 1.08f
)

data class StudioActorSpec(
    val role: String = "hero",
    val x: Float = 0.5f,
    val y: Float = 0.58f,
    val scale: Float = 1.0f,
    val targetScale: Float = 1.0f,
    val facing: Int = 1,
    val mood: String = "determined",
    val action: String = "idle"
)

data class PointerCallout(
    val label: String,
    val x: Float,
    val y: Float
)

data class SceneScript(
    val sceneId: Int,
    val tagalogNarration: String,
    val backgroundPrompt: String,
    val cameraMotion: CameraMotion,
    val actorRole: ActorRole,
    val actorAction: ActorAction,
    val worldFx: WorldFx,
    val statusPill: StatusPill = StatusPill.NONE,
    val calloutBanner: String = "",
    val hudWidget: HudWidget = HudWidget.NONE,
    val hudLabel: String = "",
    val hudFromValue: Int = 0,
    val hudToValue: Int = 100,
    val checklistItems: List<String> = emptyList(),
    val shotFraming: ShotFraming = ShotFraming.AUTO,
    val characterPose: CharacterPose = CharacterPose.AUTO,
    val handProp: HandProp = HandProp.NONE,
    val shotType: ShotType = ShotType.AUTO,
    val secondaryActorRole: ActorRole? = null,
    val expression: ActorExpression = ActorExpression.HAPPY_TALK,
    val headgear: ActorHeadgear = ActorHeadgear.NONE,
    val metaphorVisual: MetaphorVisual = MetaphorVisual.NONE,
    val topicPillLabel: String = "",
    val environmentTheme: EnvironmentTheme? = null,
    val cutawaySubject: CutawaySubject? = null,
    val characterGender: CharacterGender? = null,
    val characterAge: CharacterAge? = null,
    val characterOutfit: CharacterOutfit? = null,
    val outfitColorHex: String = "",
    val hairColorHex: String = "",
    val cutawayStage: CutawayStage? = null,
    val cutawayDiagramPrompt: String = "",
    val flowDirection: FlowDirection = FlowDirection.LEFT_TO_RIGHT,
    val diagramType: DynamicDiagramType = DynamicDiagramType.NONE,
    val leftLabel: String = "",
    val rightLabel: String = "",
    val step1: String = "",
    val step2: String = "",
    val step3: String = "",
    val pointerCallouts: List<PointerCallout> = emptyList(),
    val visualDescription: String = "",
    val hasCharacter: Boolean? = null,
    val lightingState: LightingState = LightingState.AUTO,
    val hudUnit: String = "%",
    val sfxCues: List<String> = emptyList(),
    val customSvg: String = "",
    val speaker: String = "",
    val durationSec: Double = 0.0,
    val bgTheme: String = "",
    val cameraSpec: StudioCameraSpec? = null,
    val actors: List<StudioActorSpec> = emptyList(),
    val fxKey: String = "",
    val episodeTitle: String = "",
    val storyNiche: StoryNiche? = null,
    val imageQuery: String = "",
    val imageSource: String = "auto",
    val videoQuery: String = "",
    val mediaFile: String = ""
) {
    val effectiveVisualDescription: String
        get() = visualDescription.ifBlank { backgroundPrompt }
}

data class WordTiming(
    val word: String,
    val startMs: Double,
    val endMs: Double
)

data class TimelineScene(
    val scene: SceneScript,
    val startMs: Double,
    val endMs: Double,
    val wordTimings: List<WordTiming>,
    val backdropBitmap: Bitmap? = null
) {
    val durationMs: Double
        get() = (endMs - startMs).coerceAtLeast(1.0)
}

data class PronunciationEntry(
    val original: String,
    val spoken: String
)

data class ImportedClipItem(
    val uriString: String,
    val displayName: String,
    val isVideo: Boolean
)

enum class SceneMediaType {
    VIDEO,
    IMAGE;

    companion object {
        fun fromRaw(raw: String?): SceneMediaType {
            val clean = raw?.trim()?.uppercase() ?: return VIDEO
            return entries.firstOrNull { it.name == clean } ?: VIDEO
        }
    }
}

data class SceneVideoAttachment(
    val sceneId: Int,
    val uriString: String,
    val displayName: String,
    val mediaType: SceneMediaType = SceneMediaType.VIDEO
)

data class ElevenLabsKeyEntry(
    val key: String,
    val remainingChars: Int? = null,
    val limitChars: Int? = null,
    val tier: String? = null,
    val lastError: String? = null,
    val lastCheckedAtMs: Long = 0L
) {
    val maskedKey: String
        get() = if (key.length <= 10) "****" else "${key.take(6)}...${key.takeLast(4)}"
}

enum class TtsProviderType(
    val storageKey: String,
    val displayName: String,
    val subtitle: String,
    val badge: String? = null
) {
    ELEVEN_LABS(
        storageKey = "elevenlabs",
        displayName = "ElevenLabs",
        subtitle = "Cloud AI voices with exact word-level timestamps",
        badge = null
    ),
    EDGE_VOICE(
        storageKey = "edge",
        displayName = "Edge Voice",
        subtitle = "Free, no login, no API key (Microsoft Read Aloud)",
        badge = "EXPERIMENTAL"
    ),
    PHONE_VOICE(
        storageKey = "phone",
        displayName = "Phone Voice",
        subtitle = "Free, offline, no login (Android Text-to-Speech)",
        badge = "OFFLINE"
    );

    companion object {
        fun fromRaw(raw: String?): TtsProviderType {
            val clean = raw?.trim()?.lowercase() ?: return ELEVEN_LABS
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.storageKey == clean
            } ?: ELEVEN_LABS
        }
    }
}

data class PhoneTtsVoiceInfo(
    val name: String,
    val localeTag: String,
    val label: String,
    val requiresNetwork: Boolean = false
)

data class TtsFallbackPrompt(
    val failedProvider: TtsProviderType,
    val failedSceneNumber: Int,
    val totalScenes: Int,
    val reason: String,
    val availableAlternatives: List<TtsProviderType>,
    val batchItemsJson: String
)

enum class VideoQualityPreset(
    val storageKey: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String,
    val bitrateBps: Int
) {
    LOW(
        storageKey = "low",
        displayName = "Low (6 Mbps)",
        shortLabel = "Low 6M",
        subtitle = "Smaller file & faster encoding",
        bitrateBps = 6_000_000
    ),
    STANDARD(
        storageKey = "standard",
        displayName = "Standard (9 Mbps)",
        shortLabel = "Std 9M",
        subtitle = "Balanced crispness & size",
        bitrateBps = 9_000_000
    ),
    HIGH(
        storageKey = "high",
        displayName = "High (12 Mbps)",
        shortLabel = "High 12M",
        subtitle = "Maximum clarity & detail",
        bitrateBps = 12_000_000
    );

    companion object {
        fun fromRaw(raw: String?): VideoQualityPreset {
            val clean = raw?.trim()?.lowercase() ?: return HIGH
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.storageKey == clean
            } ?: HIGH
        }
    }
}

enum class CaptionPillStyle {
    DARK_GLASS,
    SOLID_DARK,
    LIGHT_CREAM,
    ACCENT_BORDER,
    NONE
}

enum class CaptionStylePreset(
    val storageKey: String,
    val displayName: String,
    val description: String,
    val fontSizeScale: Float,
    val textColorArgb: Int,
    val highlightColorArgb: Int,
    val dangerColorArgb: Int,
    val strokeColorArgb: Int,
    val pillStyle: CaptionPillStyle,
    val pillFillArgb: Int,
    val pillBorderArgb: Int
) {
    CLASSIC_DARK(
        storageKey = "classic_dark",
        displayName = "Classic Dark",
        description = "Medium • White & Gold • Dark pill",
        fontSizeScale = 1.0f,
        textColorArgb = 0xFFFFFFFF.toInt(),
        highlightColorArgb = 0xFFFFD60A.toInt(),
        dangerColorArgb = 0xFFFF453A.toInt(),
        strokeColorArgb = 0xFF0B0E14.toInt(),
        pillStyle = CaptionPillStyle.DARK_GLASS,
        pillFillArgb = 0xC8080B14.toInt(),
        pillBorderArgb = 0x44FFFFFF.toInt()
    ),
    BOLD_CYAN(
        storageKey = "bold_cyan",
        displayName = "Bold Cyan",
        description = "Large • White & Cyan • Deep pill",
        fontSizeScale = 1.18f,
        textColorArgb = 0xFFFFFFFF.toInt(),
        highlightColorArgb = 0xFF22D3EE.toInt(),
        dangerColorArgb = 0xFFFF4D6D.toInt(),
        strokeColorArgb = 0xFF060912.toInt(),
        pillStyle = CaptionPillStyle.SOLID_DARK,
        pillFillArgb = 0xEB0B0F1C.toInt(),
        pillBorderArgb = 0x8022D3EE.toInt()
    ),
    CLEAN_CORAL(
        storageKey = "clean_coral",
        displayName = "No Pill Outline",
        description = "Large • White & Coral • No pill",
        fontSizeScale = 1.14f,
        textColorArgb = 0xFFFFFFFF.toInt(),
        highlightColorArgb = 0xFFFF7854.toInt(),
        dangerColorArgb = 0xFFFF3B30.toInt(),
        strokeColorArgb = 0xFF07090F.toInt(),
        pillStyle = CaptionPillStyle.NONE,
        pillFillArgb = 0x00000000,
        pillBorderArgb = 0x00000000
    ),
    PAPER_AMBER(
        storageKey = "paper_amber",
        displayName = "Warm Paper",
        description = "Compact • Ink & Amber • Cream pill",
        fontSizeScale = 0.94f,
        textColorArgb = 0xFF111827.toInt(),
        highlightColorArgb = 0xFFD97706.toInt(),
        dangerColorArgb = 0xFFDC2626.toInt(),
        strokeColorArgb = 0xFFFAF6EE.toInt(),
        pillStyle = CaptionPillStyle.LIGHT_CREAM,
        pillFillArgb = 0xEBFAF6EE.toInt(),
        pillBorderArgb = 0x55111827.toInt()
    ),
    NEON_MINT(
        storageKey = "neon_mint",
        displayName = "Neon Mint",
        description = "Medium+ • Crisp & Mint • Glow border",
        fontSizeScale = 1.08f,
        textColorArgb = 0xFFF8FAFC.toInt(),
        highlightColorArgb = 0xFF34D399.toInt(),
        dangerColorArgb = 0xFFFB7185.toInt(),
        strokeColorArgb = 0xFF050811.toInt(),
        pillStyle = CaptionPillStyle.ACCENT_BORDER,
        pillFillArgb = 0xD90A121E.toInt(),
        pillBorderArgb = 0x9934D399.toInt()
    );

    companion object {
        fun fromRaw(raw: String?): CaptionStylePreset {
            val clean = raw?.trim()?.lowercase() ?: return CLASSIC_DARK
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.storageKey == clean
            } ?: CLASSIC_DARK
        }
    }
}

enum class Safe3dMode(
    val storageKey: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String
) {
    AUTO(
        storageKey = "auto",
        displayName = "Auto (3D Doctor)",
        shortLabel = "Auto",
        subtitle = "Uses highest tier verified by 3D Doctor for this phone"
    ),
    TIER_0(
        storageKey = "tier_0",
        displayName = "Tier 0 • Standard",
        shortLabel = "Tier 0",
        subtitle = "Full WebGL + PixelCopy capture (default)"
    ),
    TIER_1(
        storageKey = "tier_1",
        displayName = "Tier 1 • Safe WebGL",
        shortLabel = "Tier 1",
        subtitle = "WebGL1 fallback, antialias off, default GPU preference"
    ),
    TIER_2(
        storageKey = "tier_2",
        displayName = "Tier 2 • Compatibility",
        shortLabel = "Tier 2",
        subtitle = "Safe WebGL + direct canvas capture (no DOM overlays)"
    );

    companion object {
        fun fromRaw(raw: String?): Safe3dMode {
            val clean = raw?.trim()?.lowercase() ?: return AUTO
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.storageKey == clean
            } ?: AUTO
        }
    }
}

enum class Safe3dTier(
    val level: Int,
    val storageKey: String,
    val displayName: String,
    val shortLabel: String
) {
    TIER_0_STANDARD(0, "tier_0", "Tier 0 • Standard WebGL", "Tier 0"),
    TIER_1_SAFE_WEBGL(1, "tier_1", "Tier 1 • Safe WebGL", "Tier 1"),
    TIER_2_COMPAT_CAPTURE(2, "tier_2", "Tier 2 • Compatibility Capture", "Tier 2");

    companion object {
        fun fromRaw(raw: String?): Safe3dTier? {
            val clean = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.storageKey == clean || it.level.toString() == clean
            }
        }
    }
}

enum class Doctor3dStatus(val displayLabel: String) {
    UNTESTED("Not Tested"),
    OK("OK"),
    NEEDS_SAFE_MODE("Needs Safe Mode"),
    NOT_SUPPORTED("Not Supported");

    companion object {
        fun fromRaw(raw: String?): Doctor3dStatus {
            val clean = raw?.trim()?.uppercase() ?: return UNTESTED
            return entries.firstOrNull { it.name == clean } ?: UNTESTED
        }
    }
}

data class Doctor3dReport(
    val status: Doctor3dStatus = Doctor3dStatus.UNTESTED,
    val recommendedTier: Safe3dTier = Safe3dTier.TIER_0_STANDARD,
    val tierTested: Safe3dTier = Safe3dTier.TIER_0_STANDARD,
    val rendererString: String = "",
    val webGlVersion: String = "",
    val maxTextureSize: Int = 0,
    val isSoftwareRenderer: Boolean = false,
    val avgFrameMs: Double = 0.0,
    val hasNonBlankFrames: Boolean = false,
    val framesDiffer: Boolean = false,
    val contextLost: Boolean = false,
    val summaryMessage: String = "",
    val deviceModel: String = "",
    val androidVersion: String = "",
    val appVersionCode: Int = 0,
    val testedAtMs: Long = 0L
)

data class PreRender3dScanResult(
    val maxTriangles: Long = 0L,
    val maxDrawCalls: Long = 0L,
    val avgSeekMs: Double = 0.0,
    val avgFrameMs: Double = 0.0,
    val estimatedTotalCaptureSec: Double = 0.0,
    val sampleCount: Int = 0,
    val blankSamplesCount: Int = 0,
    val rendererString: String = "",
    val drawingBufferMismatch: Boolean = false,
    val warnings: List<String> = emptyList()
)

data class Safe3dFallbackPrompt(
    val failedTier: Safe3dTier,
    val suggestedTier: Safe3dTier,
    val sceneNumber: Int,
    val reason: String,
    val batchItemsJson: String
)

val DEFAULT_SECONDARY_SPEAKERS: List<String> = listOf("cat", "elder", "lola", "secondary")

data class ExtraVoiceSlot(
    val id: String,
    val label: String,
    val speakerNames: List<String> = emptyList(),
    val elevenLabsVoiceId: String = "",
    val edgeVoice: String = "",
    val phoneVoice: String = ""
) {
    fun effectiveVoiceFor(provider: TtsProviderType): String = when (provider) {
        TtsProviderType.ELEVEN_LABS -> elevenLabsVoiceId
        TtsProviderType.EDGE_VOICE -> edgeVoice
        TtsProviderType.PHONE_VOICE -> phoneVoice
    }.replace("\r", "").replace("\n", "").trim()

    companion object {
        fun normalizeSpeakerTags(raw: List<String>): List<String> {
            val seen = LinkedHashSet<String>()
            val out = mutableListOf<String>()
            for (item in raw) {
                val clean = item.replace("\r", "").replace("\n", "").trim()
                if (clean.isNotEmpty() && seen.add(clean.lowercase())) {
                    out.add(clean)
                }
            }
            return out
        }

        fun toJsonArray(slots: List<ExtraVoiceSlot>): org.json.JSONArray {
            val arr = org.json.JSONArray()
            slots.forEach { slot ->
                val cleanId = slot.id.trim()
                if (cleanId.isNotEmpty()) {
                    arr.put(
                        org.json.JSONObject().apply {
                            put("id", cleanId)
                            put("label", slot.label.trim().ifBlank { "Extra Voice" })
                            put("speaker_names", org.json.JSONArray(normalizeSpeakerTags(slot.speakerNames)))
                            put("elevenlabs_voice_id", slot.elevenLabsVoiceId.replace("\r", "").replace("\n", "").trim())
                            put("edge_voice", slot.edgeVoice.replace("\r", "").replace("\n", "").trim())
                            put("phone_voice", slot.phoneVoice.replace("\r", "").replace("\n", "").trim())
                        }
                    )
                }
            }
            return arr
        }

        fun fromJsonArray(arr: org.json.JSONArray?): List<ExtraVoiceSlot> {
            if (arr == null) return emptyList()
            val out = mutableListOf<ExtraVoiceSlot>()
            val seenIds = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim().ifBlank { "extra_voice_${i + 1}" }
                if (!seenIds.add(id)) continue
                val label = obj.optString("label", "").trim().ifBlank { "Character ${i + 3}" }
                val rawSpeakers = obj.optJSONArray("speaker_names")
                val speakerNames = buildList {
                    if (rawSpeakers != null) {
                        for (k in 0 until rawSpeakers.length()) {
                            val s = rawSpeakers.optString(k, "").trim()
                            if (s.isNotEmpty()) add(s)
                        }
                    }
                }
                out.add(
                    ExtraVoiceSlot(
                        id = id,
                        label = label,
                        speakerNames = normalizeSpeakerTags(speakerNames),
                        elevenLabsVoiceId = obj.optString("elevenlabs_voice_id", "").replace("\r", "").replace("\n", "").trim(),
                        edgeVoice = obj.optString("edge_voice", "").replace("\r", "").replace("\n", "").trim(),
                        phoneVoice = obj.optString("phone_voice", "").replace("\r", "").replace("\n", "").trim()
                    )
                )
            }
            return out
        }
    }
}

object AudioMasteringPresets {
    const val MIN_VOICE_PITCH_SEMITONES = -1.5f
    const val MAX_VOICE_PITCH_SEMITONES = 1.0f

    const val HORROR_DOCU_NOIR_PITCH_SEMITONES = -0.85f
    const val HORROR_DOCU_NOIR_SWOOSH_ENABLED = false
    const val HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED = true

    const val EXPLAINER_OTHER_PITCH_SEMITONES = 0.0f
    const val EXPLAINER_OTHER_SWOOSH_ENABLED = true
    const val EXPLAINER_OTHER_DARK_AMBIENCE_ENABLED = false
}

enum class BgmSourceMode(
    val storageKey: String,
    val label: String,
    val subtitle: String
) {
    NONE(
        storageKey = "none",
        label = "None (Off)",
        subtitle = "Disables BGM completely (0.0x gain)"
    ),
    DARK_HORROR_DRONE(
        storageKey = "dark_horror_drone",
        label = "Dark Horror Drone",
        subtitle = "Built-in suspense / documentary atmospheric drone"
    ),
    AMBIENT_LOFI_SYNTH(
        storageKey = "ambient_lofi_synth",
        label = "Ambient Lo-Fi Synth",
        subtitle = "Built-in 84 BPM chill synth progression"
    ),
    CUSTOM_AUDIO(
        storageKey = "custom_audio",
        label = "Custom Audio (.mp3 / .wav)",
        subtitle = "Uses your imported background audio file"
    );

    companion object {
        fun fromRaw(raw: String?): BgmSourceMode? {
            val clean = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull {
                it.name.lowercase() == clean || it.storageKey == clean
            }
        }
    }
}

data class StudioSettings(
    val elevenLabsKeys: List<ElevenLabsKeyEntry> = emptyList(),
    val selectedVoiceId: String = "N2IVS1w4EtoT3dr4eOWO",
    val secondaryVoiceId: String = "",
    val ttsBaseUrl: String = "https://api.elevenlabs.io",
    val ttsModelId: String = "eleven_v4",
    val directScriptText: String = "",
    val customSpritePaths: Map<String, String> = emptyMap(),
    val spriteStickerOutline: Boolean = true,
    val customBgmPath: String = "",
    val customBgmName: String = "",
    val bgmSourceMode: BgmSourceMode = BgmSourceMode.DARK_HORROR_DRONE,
    val pronunciationDictionary: List<PronunciationEntry> = emptyList(),
    val narrationSpeed: Float = 1.0f,
    val ttsProvider: TtsProviderType = TtsProviderType.ELEVEN_LABS,
    val edgePrimaryVoice: String = "fil-PH-BlessicaNeural",
    val edgeSecondaryVoice: String = "fil-PH-AngeloNeural",
    val phonePrimaryVoice: String = "",
    val phoneSecondaryVoice: String = "",
    val secondarySpeakerNames: List<String> = DEFAULT_SECONDARY_SPEAKERS,
    val extraVoiceSlots: List<ExtraVoiceSlot> = emptyList(),
    val videoQuality: VideoQualityPreset = VideoQualityPreset.HIGH,
    val captionStyle: CaptionStylePreset = CaptionStylePreset.CLASSIC_DARK,
    val safe3dMode: Safe3dMode = Safe3dMode.AUTO,
    val doctor3dReport: Doctor3dReport? = null,
    val rememberedDevice3dTier: Safe3dTier? = null,
    val freesoundApiKey: String = "",
    val sceneTransitionSwooshEnabled: Boolean = AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED,
    val darkAmbienceBedEnabled: Boolean = AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED,
    val voicePitchSemitones: Float = AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES,
    val burnCaptionsEnabled: Boolean = false,
    val exportSrtFileEnabled: Boolean = true,
    val pexelsApiKey: String = "",
    val sceneVideoClips: List<SceneVideoAttachment> = emptyList()
) {
    val effectiveTtsBaseUrl: String
        get() = ttsBaseUrl.ifBlank { "https://api.elevenlabs.io" }.replace("\r", "").replace("\n", "").trim()

    val effectiveTtsModelId: String
        get() = ttsModelId.ifBlank { "eleven_v4" }.replace("\r", "").replace("\n", "").trim()

    val effectiveVoiceId: String
        get() = selectedVoiceId.ifBlank { "N2IVS1w4EtoT3dr4eOWO" }.replace("\r", "").replace("\n", "").trim()

    val effectiveSecondaryVoiceId: String
        get() = secondaryVoiceId.replace("\r", "").replace("\n", "").trim()

    val effectiveEdgePrimaryVoice: String
        get() = edgePrimaryVoice.ifBlank { "fil-PH-BlessicaNeural" }.replace("\r", "").replace("\n", "").trim()

    val effectiveEdgeSecondaryVoice: String
        get() = edgeSecondaryVoice.ifBlank { "fil-PH-AngeloNeural" }.replace("\r", "").replace("\n", "").trim()

    val effectivePhonePrimaryVoice: String
        get() = phonePrimaryVoice.replace("\r", "").replace("\n", "").trim()

    val effectivePhoneSecondaryVoice: String
        get() = phoneSecondaryVoice.replace("\r", "").replace("\n", "").trim()

    val effectiveFreesoundApiKey: String
        get() = freesoundApiKey.replace("\r", "").replace("\n", "").trim()

    val effectivePexelsApiKey: String
        get() = pexelsApiKey.replace("\r", "").replace("\n", "").trim()

    val effectiveVoicePitchSemitones: Float
        get() = voicePitchSemitones.coerceIn(
            AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
            AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
        )
}

enum class PipelineStep(val label: String, val index: Int) {
    IDLE("Ready", 0),
    SCRIPT("Script", 1),
    AUDIO("Audio", 2),
    ART("Art", 3),
    PUPPET_RENDER("Puppet Render", 4),
    MUXING("Muxing", 5),
    COMPLETED("Done", 6),
    ERROR("Error", -1)
}

data class RenderCheckpointSummary(
    val title: String,
    val lastRenderedFrameIndex: Int,
    val totalFrames: Int,
    val pauseReason: String,
    val providerName: String,
    val savedAtMs: Long
)

data class GenerationProgress(
    val step: PipelineStep = PipelineStep.IDLE,
    val stepProgress: Float = 0f,
    val overallProgress: Float = 0f,
    val statusMessage: String = "Ready to create your animated story",
    val sceneCount: Int = 0,
    val currentSceneIndex: Int = 0,
    val providerInfo: String = "",
    val outputVideoUri: Uri? = null,
    val outputDisplayName: String? = null,
    val errorMessage: String? = null,
    val isRunning: Boolean = false,
    val generatedScenesPreview: List<TimelineScene> = emptyList(),
    val queuedBatchCount: Int = 0,
    val currentBatchIndex: Int = 0,
    val totalBatchCount: Int = 0,
    val completedBatchCount: Int = 0,
    val fallbackPrompt: TtsFallbackPrompt? = null,
    val safe3dFallbackPrompt: Safe3dFallbackPrompt? = null,
    val last3dScanResult: PreRender3dScanResult? = null,
    val thermalPausedMessage: String? = null,
    val canResume: Boolean = false,
    val warnings: List<String> = emptyList()
)

data class SavedVideoItem(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val coverFilePath: String? = null
)
