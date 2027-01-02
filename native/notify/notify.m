// Shows notifications on a Mac. Java still does that the way macOS had before 2018, and macOS refuses that way for good once
// an app has used the newer one. MacNotifications.kt loads this. Nothing in here may fail, because Glaud may be recording.
#import <UserNotifications/UserNotifications.h>

static BOOL asked; // never outside of the app, where macOS takes none
static NSString *showRequest;

@interface GlaudNotifications : NSObject <UNUserNotificationCenterDelegate>
@end

@implementation GlaudNotifications

/** Without this, macOS shows nothing while Glaud is the app in front. Its window may be closed all the same. */
- (void)userNotificationCenter:(UNUserNotificationCenter *)center willPresentNotification:(UNNotification *)notification
         withCompletionHandler:(void (^)(UNNotificationPresentationOptions))show {
    show(UNNotificationPresentationOptionBanner | UNNotificationPresentationOptionList | UNNotificationPresentationOptionSound);
}

/** Somebody clicked on one and wants to see Glaud, which opens its window when it finds this file. */
- (void)userNotificationCenter:(UNUserNotificationCenter *)center didReceiveNotificationResponse:(UNNotificationResponse *)response
         withCompletionHandler:(void (^)(void))done {
    [NSFileManager.defaultManager createFileAtPath:showRequest contents:nil attributes:nil];
    done();
}

@end

/** macOS asks whether Glaud may send any, once and for all. Nothing here waits for the answer, because macOS remembers it. */
void glaud_ask(const char *file) {
    @try {
        // macOS ends every other program that asks for the center, such as the one that runs the tests, and @catch does not help.
        NSBundle *app = NSBundle.mainBundle;
        if (!app.bundleIdentifier || ![[app objectForInfoDictionaryKey:@"CFBundlePackageType"] isEqual:@"APPL"]) return;
        static GlaudNotifications *delegate; // the center does not keep it
        delegate = [GlaudNotifications new];
        showRequest = @(file);
        UNUserNotificationCenter *center = UNUserNotificationCenter.currentNotificationCenter;
        center.delegate = delegate;
        [center requestAuthorizationWithOptions:UNAuthorizationOptionAlert | UNAuthorizationOptionSound
                              completionHandler:^(BOOL yes, NSError *error) {}];
        asked = YES;
    } @catch (NSException *e) {
    }
}

/** False if macOS takes none from here. A new one replaces the last one with the same title. */
bool glaud_notify(const char *title, const char *text, bool sound) {
    if (!asked) return false;
    @try {
        UNMutableNotificationContent *content = [UNMutableNotificationContent new];
        content.title = @(title);
        content.body = @(text);
        if (sound) content.sound = UNNotificationSound.defaultSound;
        UNNotificationRequest *request = [UNNotificationRequest requestWithIdentifier:content.title content:content trigger:nil];
        [UNUserNotificationCenter.currentNotificationCenter addNotificationRequest:request withCompletionHandler:nil];
        return true;
    } @catch (NSException *e) {
        return false;
    }
}
