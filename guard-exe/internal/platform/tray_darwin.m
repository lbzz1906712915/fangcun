//go:build darwin

#import <Cocoa/Cocoa.h>

extern void goTrayAction(int action);

static NSStatusItem *gItem = nil;
static NSMenu *gMenu = nil;
static id gTarget = nil;

@interface FCTrayTarget : NSObject
- (void)onButton:(id)sender;
- (void)onMenu:(id)sender;
@end

@implementation FCTrayTarget

- (void)onButton:(id)sender {
    NSEvent *ev = [NSApp currentEvent];
    BOOL wantsMenu = NO;
    if (ev != nil) {
        NSEventType t = ev.type;
        if (t == NSEventTypeRightMouseUp || t == NSEventTypeRightMouseDown ||
            (ev.modifierFlags & NSEventModifierFlagControl) != 0) {
            wantsMenu = YES;
        }
    }
    if (wantsMenu) {
        [gItem popUpStatusItemMenu:gMenu];
    } else {
        goTrayAction(1);
    }
}

- (void)onMenu:(id)sender {
    NSMenuItem *item = (NSMenuItem *)sender;
    goTrayAction((int)item.tag);
}

@end

static void fc_add_item(NSString *title, NSInteger tag) {
    NSMenuItem *item = [[NSMenuItem alloc] initWithTitle:title action:@selector(onMenu:) keyEquivalent:@""];
    item.target = gTarget;
    item.tag = tag;
    [gMenu addItem:item];
}

void fc_tray_start(const void *data, int len, const char *tip) {
    @autoreleasepool {
        [NSApplication sharedApplication];
        [NSApp setActivationPolicy:NSApplicationActivationPolicyAccessory];

        gTarget = [[FCTrayTarget alloc] init];
        gItem = [[NSStatusBar systemStatusBar] statusItemWithLength:NSSquareStatusItemLength];

        if (data != NULL && len > 0) {
            NSData *png = [NSData dataWithBytes:data length:(NSUInteger)len];
            NSImage *img = [[NSImage alloc] initWithData:png];
            if (img != nil) {
                img.size = NSMakeSize(18, 18);
                img.template = NO;
                gItem.button.image = img;
            }
        }
        gItem.button.imagePosition = NSImageOnly;
        gItem.button.toolTip = [NSString stringWithUTF8String:tip];
        gItem.button.target = gTarget;
        gItem.button.action = @selector(onButton:);
        [gItem.button sendActionOn:(NSEventMaskLeftMouseUp | NSEventMaskRightMouseUp)];

        gMenu = [[NSMenu alloc] initWithTitle:@"方寸"];
        fc_add_item(@"打开状态页", 1);
        fc_add_item(@"配对", 2);
        fc_add_item(@"打开日志目录", 3);
        fc_add_item(@"检查更新", 4);
        [gMenu addItem:[NSMenuItem separatorItem]];
        fc_add_item(@"退出方寸", 5);

        [NSApp run];
    }
}

void fc_tray_quit(void) {
    dispatch_async(dispatch_get_main_queue(), ^{
        [NSApp terminate:nil];
    });
}
