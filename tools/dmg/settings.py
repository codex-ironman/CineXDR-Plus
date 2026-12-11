# dmgbuild layout for the CineXDR DMG (tools/mac-dmg.sh passes app, background and icon as defines).
# dmgbuild writes the window's .DS_Store itself, so no Finder window is opened while building.
app = defines["app"]
files = [app]
symlinks = {"Applications": "/Applications"}
icon = defines.get("icon")
background = defines["background"]
format = "UDZO"
filesystem = "HFS+"
show_status_bar = False
show_tab_view = False
show_toolbar = False
show_pathbar = False
show_sidebar = False
window_rect = ((200, 120), (540, 340))
default_view = "icon-view"
arrange_by = None
icon_size = 112
text_size = 13
icon_locations = {"CineXDR.app": (140, 150), "Applications": (400, 150)}
