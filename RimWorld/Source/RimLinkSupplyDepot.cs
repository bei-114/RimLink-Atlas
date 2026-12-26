using System;
using System.Collections.Generic;
using RimWorld;
using Verse;

namespace MinecraftRimLink
{
    /// A vanilla storage shelf that can ship its mapped contents to a bound Minecraft chest.
    public sealed class RimLinkSupplyDepot : Building_Storage
    {
        public override IEnumerable<Gizmo> GetGizmos()
        {
            foreach (Gizmo gizmo in base.GetGizmos()) yield return gizmo;
            RimLinkGameComponent component = Current.Game == null ? null : Current.Game.GetComponent<RimLinkGameComponent>();
            Command_Action ship = new Command_Action();
            ship.defaultLabel = "跨界物资";
            ship.defaultDesc = "选择发往 Minecraft 的物资与数量，查看收货箱容量和两端回执，或将这里设为收货点。确认发货后会扣除实物并创建存档。";
            ship.action = delegate
            {
                if (component == null) { Messages.Message("No loaded game component.", MessageTypeDefOf.RejectInput, false); return; }
                try { Find.WindowStack.Add(new DepotWindow(this, component)); }
                catch (Exception error) { Messages.Message(error.Message, MessageTypeDefOf.RejectInput, false); }
            };

            yield return ship;
        }

        public override string GetInspectString()
        {
            string text = base.GetInspectString();
            RimLinkGameComponent component = Current.Game == null ? null : Current.Game.GetComponent<RimLinkGameComponent>();
            if (component != null)
            {
                if (component.BoundChannel != "") text += "\nRimLink  " + component.BoundChannel;
                if (component.ReceivesHere(this)) text += "  ·  收货点";
                string plan = component.RestockHint(this);
                if (plan != "") text += "\n" + plan;
                if (component.LastShipment != "") text += "\n" + component.DepotReceipt;
            }
            return text;
        }
    }
}
