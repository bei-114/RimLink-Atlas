using System;
using System.IO;
using System.Text;
using System.Xml;
using System.Collections.Generic;

namespace MinecraftRimLink
{
    public sealed class Request
    {
        public string Id, Channel, Item;
        public int Count;
    }

    public static class Protocol
    {
        public const int MaxBytes = 16384;

        public static bool ValidId(string value)
        {
            if (value == null || value.Length != 32) return false;
            foreach (char c in value) if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
            return true;
        }

        public static bool ValidChannel(string value)
        {
            if (value == null || value.Length < 8 || value.Length > 64) return false;
            foreach (char c in value) if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '-' || c == '_')) return false;
            return true;
        }

        public static string RootDirectory()
        {
            string value = Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_DIR");
            if (String.IsNullOrEmpty(value)) value = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MinecraftRimLink");
            if (!Path.IsPathFullyQualified(value)) throw new InvalidDataException("MINECRAFT_RIMLINK_DIR must be an absolute path.");
            return Path.GetFullPath(value);
        }

        public static string ChannelDirectory(string channel)
        {
            if (!ValidChannel(channel)) throw new InvalidDataException("Invalid channel.");
            return Path.Combine(RootDirectory(), "channels", channel);
        }

        private static readonly string[] AllowedSubDirectories = { "requests", "acks", "rw-requests", "rw-acks" };

        public static string ChannelSubDirectory(string channel, string sub)
        {
            if (Array.IndexOf(AllowedSubDirectories, sub) < 0) throw new InvalidDataException("Invalid mailbox subdirectory.");
            return Path.Combine(ChannelDirectory(channel), sub);
        }

        public static bool ValidItem(string item)
        {
            return Goods.DefFor(item)!=null;
        }

        private static Dictionary<string, string> Read(string path, string root, params string[] fields)
        {
            byte[] data;
            using (FileStream file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read))
            {
                if (file.Length < 1 || file.Length > MaxBytes) throw new InvalidDataException("XML size must be 1..16384 bytes.");
                data = new byte[(int)file.Length];
                int offset = 0;
                while (offset < data.Length)
                {
                    int n = file.Read(data, offset, data.Length - offset);
                    if (n == 0) throw new InvalidDataException("Truncated XML.");
                    offset += n;
                }
                if (file.ReadByte() != -1) throw new InvalidDataException("XML grew during read.");
            }
            XmlReaderSettings settings = new XmlReaderSettings();
            settings.DtdProcessing = DtdProcessing.Prohibit;
            settings.XmlResolver = null;
            settings.MaxCharactersInDocument = MaxBytes;
            XmlDocument document = new XmlDocument();
            document.XmlResolver = null;
            using (MemoryStream buffer = new MemoryStream(data))
            using (XmlReader reader = XmlReader.Create(buffer, settings)) document.Load(reader);
            XmlElement element = document.DocumentElement;
            if (element == null || element.Name != root || element.NamespaceURI != "" || element.Attributes.Count != 1 || element.GetAttribute("version") != "1") throw new InvalidDataException("Invalid XML root or version.");
            Dictionary<string, string> values = new Dictionary<string, string>(StringComparer.Ordinal);
            foreach (XmlNode node in element.ChildNodes)
            {
                if (node.NodeType == XmlNodeType.Whitespace || node.NodeType == XmlNodeType.SignificantWhitespace) continue;
                XmlElement child = node as XmlElement;
                if (child == null || child.NamespaceURI != "" || child.Attributes.Count != 0 || Array.IndexOf(fields, child.Name) < 0 || values.ContainsKey(child.Name)) throw new InvalidDataException("Unexpected or duplicate XML field.");
                foreach (XmlNode text in child.ChildNodes) if (text.NodeType != XmlNodeType.Text && text.NodeType != XmlNodeType.Whitespace && text.NodeType != XmlNodeType.SignificantWhitespace) throw new InvalidDataException("Only plain text fields are allowed.");
                values.Add(child.Name, child.InnerText);
            }
            if (values.Count != fields.Length) throw new InvalidDataException("Missing XML fields.");
            return values;
        }

        public static Request ReadRequest(string path, string id, string channel)
        {
            Dictionary<string, string> values = Read(path, "RimLinkRequest", "id", "channel", "item", "count");
            int count;
            if (!ValidId(id) || values["id"] != id || values["channel"] != channel || !ValidChannel(channel)) throw new InvalidDataException("Request identity mismatch.");
            if (!ValidItem(values["item"])) throw new InvalidDataException("Unknown item.");
            if (!Int32.TryParse(values["count"], System.Globalization.NumberStyles.None, System.Globalization.CultureInfo.InvariantCulture, out count) || count < 1 || count > 256) throw new InvalidDataException("Count must be 1..256.");
            return new Request { Id = id, Channel = channel, Item = values["item"], Count = count };
        }

        public static bool AcceptedAck(string path, Request request)
        {
            return AckStatus(path,request) == "accepted";
        }

        /// Returns the strict ack status. An accepted count mismatch is an exception, not a rejection, so the sender blocks instead of refunding.
        public static string AckStatus(string path, Request request)
        {
            Dictionary<string, string> values = Read(path, "RimLinkAck", "id", "channel", "status", "count", "message");
            int count;
            if (values["id"] != request.Id || values["channel"] != request.Channel) throw new InvalidDataException("Ack identity mismatch.");
            foreach (char c in values["message"]) if (Char.IsControl(c)) throw new InvalidDataException("Control character in ack.");
            if (values["message"].Length > 200) throw new InvalidDataException("Invalid acknowledgement message length.");
            string status = values["status"];
            if (status != "accepted" && status != "rejected") throw new InvalidDataException("Invalid ack status.");
            if (!Int32.TryParse(values["count"], System.Globalization.NumberStyles.None, System.Globalization.CultureInfo.InvariantCulture, out count) || count < 0 || count > 256) throw new InvalidDataException("Invalid acknowledgement count.");
            if (status == "accepted" && count != request.Count) throw new InvalidDataException("Accepted count mismatch.");
            if (status == "rejected" && count != 0) throw new InvalidDataException("Rejected count must be zero.");
            return status;
        }

        public static bool WriteAck(string directory, string id, string channel, bool accepted, int count, string message)
        {
            if (!ValidId(id) || !ValidChannel(channel)) throw new InvalidDataException("Invalid acknowledgement identity.");
            if (message.Length > 200) message = message.Substring(0, 200);
            return WriteXml(directory, id, "RimLinkAck", new string[] { "id", id, "channel", channel, "status", accepted ? "accepted" : "rejected", "count", count.ToString(System.Globalization.CultureInfo.InvariantCulture), "message", message });
        }

        public static bool WriteRequest(string directory, Request request)
        {
            return WriteXml(directory, request.Id, "RimLinkRequest", new string[] { "id", request.Id, "channel", request.Channel, "item", request.Item, "count", request.Count.ToString(System.Globalization.CultureInfo.InvariantCulture) });
        }

        /// Stages the request as a unique .tmp file and returns its path. The final file appears only after PublishStaged.
        public static string StageRwRequest(string directory, Request request, out string finalPath)
        {
            if (!ValidId(request.Id) || !ValidChannel(request.Channel)) throw new InvalidDataException("Invalid request identity.");
            if (!ValidItem(request.Item)) throw new InvalidDataException("Unknown item.");
            if (request.Count < 1 || request.Count > 256) throw new InvalidDataException("Count must be 1..256.");
            Directory.CreateDirectory(directory);
            finalPath = Path.Combine(directory, request.Id + ".xml");
            if (File.Exists(finalPath)) throw new IOException("Final request already exists.");
            string temp = Path.Combine(directory, request.Id + "." + Guid.NewGuid().ToString("N") + ".tmp");
            WriteXmlFile(temp, "RimLinkRequest", new string[] { "id", request.Id, "channel", request.Channel, "item", request.Item, "count", request.Count.ToString(System.Globalization.CultureInfo.InvariantCulture) });
            return temp;
        }

        public static void PublishStaged(string tempPath, string finalPath)
        {
            if (!File.Exists(tempPath)) throw new IOException("Staged request file is missing.");
            if (File.Exists(finalPath)) throw new IOException("Final request already exists.");
            File.Move(tempPath, finalPath);
        }

        private static void WriteXmlFile(string path, string root, string[] fields)
        {
            XmlWriterSettings settings = new XmlWriterSettings();
            settings.Encoding = new UTF8Encoding(false);
            using (FileStream file = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                using (XmlWriter writer = XmlWriter.Create(file, settings))
                {
                    writer.WriteStartElement(root);
                    writer.WriteAttributeString("version", "1");
                    for (int i = 0; i < fields.Length; i += 2) writer.WriteElementString(fields[i], fields[i + 1]);
                    writer.WriteEndElement();
                }
                file.Flush(true);
            }
            if (new FileInfo(path).Length > MaxBytes) throw new InvalidDataException("Generated XML exceeds size cap.");
        }

        private static bool WriteXml(string directory, string id, string root, string[] fields)
        {
            Directory.CreateDirectory(directory);
            string final = Path.Combine(directory, id + ".xml");
            if (File.Exists(final)) return false;
            string temp = Path.Combine(directory, id + "." + Guid.NewGuid().ToString("N") + ".tmp");
            try
            {
                WriteXmlFile(temp, root, fields);
                File.Move(temp, final);
                return true;
            }
            catch (IOException) { if (File.Exists(final)) return false; throw; }
            finally { if (File.Exists(temp)) File.Delete(temp); }
        }
    }
}
