# Troubleshooting

This document contains tips for trying to connect to your Light Phone over USB via the Dashboard Live Connection (sometimes referred to as the Tool Manager).

## How it works

* The Live Connection/Tool Manager is a web application that runs in your computer's browser. While most web apps are hosted on a server in the cloud, the Live Connection actually runs directly on your Light Phone. When you interact with it in your browser, the data never travels anywhere outside of the USB connection between your computer and phone.
* At any time, your browser's address bar will show you whether you're looking at our cloud-based dashboard or the Live Connection. If the active URL contains `dashboard.thelightphone.com`, you're looking at our cloud-based tools. If it begins with an IP address (something like `192.169.1.22` or `[fddd:2c35:e645::43]`) _or_ an address that contains with `.local` (like http://lightphone-xxxx.local), you're talking to your device via the Live Connection.
* The reason your computer can access a web application directly from the phone is because LightOS temporarily configures it as a USB `NCM` class device. This means that your phone appears as an ethernet device - basically, a router - to your computer while it is configured this way. **Note that this configuration is only live _while_ the `Dashboard Live Connection` screen is up on your phone. The Live Connection will not work otherwise.** It's completely independent of any USB mode you may have selected in LightOS settings, and it may temporarily override those settings while active.

## Computer OS Support

The Live Connection is officially supported on:

* macOS 26 and newer
* Windows 11

And has been tested in most common browsers:
* Chrome
* Edge
* Firefox
* Safari

Since it is web-based and uses common communication methods, it may work on other platforms as well. We've observed successful connections (with no intervention) on:

* iOS/iPadOS 26 and newer
* Most modern Linux distros (check for `cdc_ncm` driver)

**See the section below for guides for other platforms that may work with some additional setup.**

## General issues

* Currently, the Live Connection's authentication requires that both the phone and computer have the same sense of what the current time is. If you're repeatedly seeing a "Bad Authentication..." error message, ensure that both devices are set to the same time / time zone.

## Platform-specific issues

### macOS 26+

To use the Dashboard Live Connection, your browser needs permission to talk to your phone over USB via a “local network”. MacOS asks to grant this permission the first time the browser tries to reach a site on one of these networks (it may have happened to you long ago). The prompt looks like this: 
![Chrome local permission prompt on macOS](.img/macos_chrome_local.png)

If you’re on macOS version 27.2.1 or newer, you can reset this permission so that you will be prompted to grant it again the next time your browser starts up.

Navigate to **System Settings->Privacy & Security->Local Network**.
Find your browser in the list of applications, and select it.
Use the - button at the bottom of the list to remove the browser from the list entirely.
Quit your browser and relaunch it. You should be prompted for “local networks” permission once again. Allow this permission if you’d like to use the Live Connection feature.

Unfortunately, on older versions of macOS (pre 27.2.x), it’s difficult to change your selection. You can toggle your browser on/off in **System Settings->Privacy & Security->Local Network**. However, we found this didn’t always work, even after restarting our computers (testing with Chrome).

If you think you’re having this issue, our advice is to:
A) use a different browser for now
B) update macOS if possible

### Windows 10

We were able to get the Live Connection up and running on Windows 10, but we had to manually install the USB `NCM` driver (this is enabled by default in Windows 11). Here are the steps we took (you should only have to do this once per phone/computer):

1. Plug your Light Phone into your computer using a USB cable that can transmit data. (The included one is great).
2. On your computer, navigate to the Toolbox for your Light Phone on [the Light Dashboard](https://dashboard.thelightphone.com).
3. Select a tool that uses the Live Connection to activate it (`Album` works as of LightOS 610). 
4. The dashboard will attempt to pass off the connection to USB. Your phone should show "Dashboard Live Connection" at the time and display a status message saying it is trying to connect. The web page on your computer should say something similar. **Do not close out the browser tab OR the Live Connection screen on your phone.**
5. On your computer, open Windows' `Device Manager` application (right click **Start->Device Manager**).
6. Look under `Other Devices` for `CDC NCM` ![Windows 10 NCM Device Manager](.img/win10_ncm_1.png)
7. Right-click it and select `Update Driver`.
8. Select `Browse My Computer for Drivers`. ![Windows 10 NCM Update Driver](.img/win10_ncm_2.png)
9. Select `Let me pick from a list...`. ![Windows 10 NCM Select From List](.img/win10_ncm_3.png)
10. Select `Network Adapters`, click `Next`. ![Windows 10 NCM Network Adapter](.img/win10_ncm_4.png)
11. Select `Microsoft` for Manufacturer and `UsbNcm Host Device` for model, click `Next`. ![Windows 10 NCM Host Device](.img/win10_ncm_5.png)
12. Confirm the warning prompt.
13. Your phone should now be able to connect automatically - you should see the status updates change on both the phone and computer, and you will be brought to the `Album` tool automatically.

### ChromeOS

We were able to get the Live Connection up and running on ChromeOS, but we had to do some manual network configuration. Here are the steps we took (you should only have to do this once per phone/computer):
1. Plug your Light Phone into your computer using a USB cable that can transmit data. (The included one is great).
2. Ensure your computer is on WiFi with a solid internet connection and temporarily unplug any wired internet connections.
3. On your computer, navigate to the Toolbox for your Light Phone on [the Light Dashboard](https://dashboard.thelightphone.com).
4. Select a tool that uses the Live Connection to activate it (`Album` works as of LightOS 610).
5. The dashboard will attempt to pass off the connection to USB. Your phone should show "Dashboard Live Connection" at the time and display a status message saying it is trying to connect. The web page on your computer should say something similar. **Do not close out the browser tab OR the Live Connection screen on your phone.**
6. Go to your Chromebook's network settings and look for a connected Ethernet device (that's actually your Light Phone pretending to be an Ethernet device over USB!)
7. Under that item turn OFF the setting `Configure IP address automatically`
8. Set the `IP Address` field to `169.254.1.2`
9. Set the `Subnet Mask` field to `255.255.0.0`
10. Clear the `Gateway` field (delete what's there, if anything)
11. Restart Chrome, go to the dashboard and try again. You may also have to unplug/replug your phone (the settings should stick).
