using System;
using UnityEngine;
using Verse;

namespace MinecraftRimLink
{
    public sealed class RimLinkSettings : ModSettings
    {
        public bool Enabled;
        public string Channel = "";
        public override void ExposeData()
        {
            Scribe_Values.Look(ref Enabled, "receiverEnabled", false, false);
            Scribe_Values.Look(ref Channel, "receiverChannel", "", false);
        }
    }

    public sealed class RimLinkMod : Mod
    {
        public static RimLinkMod Instance;
        public readonly RimLinkSettings Settings;
        private string notice = "Receiving starts only after you enable it and bind this loaded game.";

        public RimLinkMod(ModContentPack content) : base(content)
        {
            Instance = this;
            Settings = GetSettings<RimLinkSettings>();
        }

        public override string SettingsCategory() { return "Minecraft RimLink Gameplay"; }

        public override void DoSettingsWindowContents(Rect rect)
        {
            Listing_Standard listing = new Listing_Standard();
            listing.Begin(rect);
            listing.CheckboxLabeled("Enable supply receiving", ref Settings.Enabled);
            listing.Label("Channel (8..64 ASCII letters, digits, hyphen or underscore)");
            Settings.Channel = listing.TextEntry(Settings.Channel ?? "");
            RimLinkGameComponent component = Current.Game == null ? null : Current.Game.GetComponent<RimLinkGameComponent>();
            listing.Label("This save binding: " + (component == null ? "no loaded game" : component.BoundChannel == "" ? "unbound" : component.BoundChannel));
            if (listing.ButtonText("Bind channel to this loaded game"))
            {
                if (component == null || Find.Maps.Count == 0) notice = "Load or create a colony with a map first.";
                else if (!Settings.Enabled || !Protocol.ValidChannel(Settings.Channel)) notice = "Enable receiving and enter a valid channel first.";
                else
                {
                    try { component.Bind(Settings.Channel); WriteSettings(); notice = "Bound this game's player home map. Save the colony to persist the binding."; }
                    catch (InvalidOperationException error) { notice = error.Message; }
                }
            }
            if (listing.ButtonText("Unbind this loaded game"))
            {
                try {
                    if (component != null) component.Bind("");
                    notice = "This game is unbound. Save the colony to persist this change.";
                } catch (InvalidOperationException error) { notice = error.Message; }
            }
            listing.Label(notice);
            listing.Label("wood -> WoodLog, iron -> Steel, food -> RawCorn. Count 1..256. Supplies appear on empty walkable cells near the bound player home map center. Rebind if this map is removed.");
            listing.Label("Existing accepted receipts suppress repeat delivery. Reloading older saves can lose delivered supplies. There is no atomic transaction between the two games or their save files.");
            listing.End();
        }
    }
}
