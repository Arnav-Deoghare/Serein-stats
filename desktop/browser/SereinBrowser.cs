using System;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;

// Passes the site that is open in a browser on to Serein. The browser starts it for the Driftlog extension
// and sends it messages like {"site":"example.com"}, each after its length in four bytes. An empty site means
// that there is none to count. The newest one is kept in a file that Serein reads, until the browser closes.
static class SereinBrowser
{
    const int LongestMessage = 1024;
    static readonly Regex Message = new Regex("^\\s*\\{\\s*\"site\"\\s*:\\s*\"(?<site>[^\"\\\\]*)\"\\s*\\}\\s*$");
    // The same rule as in Sites.kt. A host name only, so an address or a title can never get through.
    static readonly Regex Host = new Regex("^(?=.{1,253}$)([a-z0-9_-]+(\\.[a-z0-9_-]+)*\\.?|\\[[0-9a-f:.]+\\])\\z");

    static int Main()
    {
        string folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Serein");
        string browser = BrowserName();
        if (browser == null || !Directory.Exists(folder)) return 1;
        string file = Path.Combine(folder, "browser-" + Process.GetCurrentProcess().Id + ".site");
        try
        {
            using (Stream input = Console.OpenStandardInput())
            {
                byte[] length = new byte[4];
                while (Fill(input, length))
                {
                    int size = BitConverter.ToInt32(length, 0);
                    if (size < 1 || size > LongestMessage) return 1;
                    byte[] text = new byte[size];
                    if (!Fill(input, text)) return 1;
                    Match message = Message.Match(Encoding.UTF8.GetString(text));
                    string site = message.Success ? message.Groups["site"].Value : "";
                    Save(file, browser + "\n" + (Host.IsMatch(site) ? site : "") + "\n");
                }
            }
            return 0;
        }
        finally
        {
            File.Delete(file);
            File.Delete(file + ".part");
        }
    }

    /// False when the browser has closed the connection.
    static bool Fill(Stream input, byte[] buffer)
    {
        for (int at = 0; at < buffer.Length; )
        {
            int read = input.Read(buffer, at, buffer.Length - at);
            if (read == 0) return false;
            at += read;
        }
        return true;
    }

    /// Replaces the file in one step, so Serein never reads half of it.
    static void Save(string file, string text)
    {
        File.WriteAllText(file + ".part", text);
        // Serein may be reading it at this moment.
        for (int i = 0; i < 20 && !MoveFileEx(file + ".part", file, 1); i++) System.Threading.Thread.Sleep(10);
    }

    /// The program that started this one, such as "chrome.exe". Browsers can do that through cmd.exe.
    static string BrowserName()
    {
        int id = Process.GetCurrentProcess().Id;
        for (int i = 0; i < 4; i++)
        {
            Process parent = ParentOf(id);
            if (parent == null) return null;
            if (!parent.ProcessName.Equals("cmd", StringComparison.OrdinalIgnoreCase)) return parent.ProcessName.ToLowerInvariant() + ".exe";
            id = parent.Id;
        }
        return null;
    }

    static Process ParentOf(int id)
    {
        try
        {
            using (Process child = Process.GetProcessById(id))
            {
                IntPtr[] info = new IntPtr[6];
                int size;
                if (NtQueryInformationProcess(child.Handle, 0, info, IntPtr.Size * info.Length, out size) != 0) return null;
                Process parent = Process.GetProcessById(info[5].ToInt32());
                // Windows gives numbers of closed programs to new ones.
                return parent.StartTime <= child.StartTime ? parent : null;
            }
        }
        catch (Exception) { return null; }
    }

    [DllImport("ntdll.dll")]
    static extern int NtQueryInformationProcess(IntPtr process, int what, [Out] IntPtr[] info, int size, out int written);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern bool MoveFileEx(string from, string to, int flags);
}
