using System;
using System.Collections.Generic;

namespace MinecraftRimLink
{
    // A preview from one MC frame. Only the normal transfer protocol can authorize an actual deposit.
    internal sealed class ChestStatus
    {
        internal readonly string State;
        internal readonly string Position;
        readonly Dictionary<string,int> slots = new Dictionary<string,int>();
        ChestStatus(string state, int x, int y, int z)
        {
            State = state;
            Position = x + ", " + y + ", " + z;
        }

        internal static ChestStatus Read(string[] rows)
        {
            ChestStatus result = null;
            foreach (string row in rows)
            {
                if (!row.StartsWith("I\t",StringComparison.Ordinal)) continue;
                string[] t = row.Split('\t');
                int x,y,z;
                if (result != null || t.Length != 7 || t[1] != "1" || !int.TryParse(t[3],out x)
                    || !int.TryParse(t[4],out y) || !int.TryParse(t[5],out z)
                    || x < -30000000 || x > 30000000 || z < -30000000 || z > 30000000 || y < -2048 || y > 2048) return null;
                result = new ChestStatus(t[2],x,y,z);
                switch (result.State)
                {
                    case "unbound": case "unloaded": case "busy": case "full":
                        if (t[6] != "-") return null;
                        continue;
                    case "ready": break;
                    default: return null;
                }
                if (t[6] == "-") continue;
                foreach (string pair in t[6].Split(','))
                {
                    string[] a = pair.Split(':');
                    int amount;
                    if (a.Length != 2 || a[0].Length == 0 || a[0].Length > 32 || result.slots.Count >= 131
                        || result.slots.ContainsKey(a[0]) || !int.TryParse(a[1],out amount) || amount < 0 || amount > 256) return null;
                    result.slots.Add(a[0],amount);
                }
            }
            return result;
        }

        internal int Room(string item)
        {
            int value;
            return State=="ready" && slots.TryGetValue(item,out value) ? value : 0;
        }
        internal string Describe()
        {
            switch (State)
            {
                case "unbound": return "MC 尚未绑定收货箱。请对准普通单箱，按 V → 物资运输。";
                case "unloaded": return "收货箱未加载，请靠近 MC 坐标 " + Position;
                case "busy": return "收货箱正被查看或已失效，请关闭或重新绑定单箱。";
                case "full": return "MC 签收记录已满，需核对记录。";
                default: return "MC 收货箱   " + Position + "     ·     可收量按单笔上限 256 计算";
            }
        }
    }

    internal static class DepotTransfer
    {
        internal static int Limit(int stock, ChestStatus chest, string item)
        {
            return Math.Min(stock, chest == null ? 256 : chest.Room(item));
        }

        internal static void Validate(Dictionary<string,int> stock, ChestStatus chest, string item, int amount)
        {
            if (item == null || !Protocol.ValidItem(item) || !stock.ContainsKey(item))
                throw new InvalidOperationException("请选择受支持的物资。");
            if (amount < 1 || amount > 256)
                throw new InvalidOperationException("每笔货物数量须在 1 到 256 之间。");
            if (stock[item] < amount)
                throw new InvalidOperationException("中转站库存不足，请重新核对数量。");
            if (chest != null && chest.Room(item) < amount)
                throw new InvalidOperationException("MC 当前无法接收该数量，请核对收货箱。");
        }
    }
}
