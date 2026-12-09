"""Writes the Drippy loading-screen layouts (option A) into the pack overrides: one layout per tip, all in FancyMenu
random group 1, so each load shows one of the backgrounds made by loading.py (nxile_loading_<n>.png).

Each layout: background image (scene, title, tip), a bar trough image, Drippy's live progress bar over the trough, and the
vanilla Mojang logo and progress bar hidden. The bar and its trough are fixed GUI-pixel elements centred on the screen. Usage: python -I gen_layouts.py <pack-src overrides dir>
"""
import pathlib
import sys

TIPS = 4
BAR_Y = 150   # loading.py BAR_Y: top of the 4 px fill on the 480x270 grid
W, H = 480, 270
STAMP = "1797000000000"


def uid(n, kind):
    return f"6e78696c-{kind:04x}-4000-8000-{n:012x}-{STAMP}"


def common(n, kind, anchor, x, y, w, h, auto=True, extra=""):
    req = uid(n, 0x100 + kind)
    return f"""  instance_identifier = {extra or uid(n, kind)}
  appearance_delay = no_delay
  appearance_delay_seconds = 1.0
  fade_in_v2 = no_fading
  fade_in_speed = 1.0
  fade_out = no_fading
  fade_out_speed = 1.0
  base_opacity = 1.0
  auto_sizing = {'true' if auto else 'false'}
  auto_sizing_base_screen_width = {W}
  auto_sizing_base_screen_height = {H}
  sticky_anchor = false
  anchor_point = {anchor}
  x = {x}
  y = {y}
  width = {w}
  height = {h}
  stretch_x = false
  stretch_y = false
  stay_on_screen = true
  element_loading_requirement_container_identifier = {req}
  [loading_requirement_container_meta:{req}] = [groups:][instances:]
  enable_parallax = false
  parallax_intensity_v2 = 0.5
  invert_parallax = false
  animated_offset_x = 0
  animated_offset_y = 0
  load_once_per_session = false
  in_editor_color = #FFC800FF
  layer_hidden_in_editor = false
  rotation_degrees = 0.0
  advanced_rotation_mode = false
  vertical_tilt_degrees = 0.0
  advanced_vertical_tilt_mode = false
  horizontal_tilt_degrees = 0.0
  advanced_horizontal_tilt_mode = false
"""


def hidden_vanilla(n, kind, ident):
    exe, act = uid(n, 0x200 + kind), uid(n, 0x300 + kind)
    return f"""vanilla_button {{
  button_element_executable_block_identifier = {exe}
  [executable_block:{exe}][type:generic] = [executables:]
  restartbackgroundanimations = true
  nine_slice_custom_background = false
  nine_slice_border_x = 5
  nine_slice_border_y = 5
  navigatable = true
  widget_active_state_requirement_container_identifier = {act}
  [loading_requirement_container_meta:{act}] = [groups:][instances:]
  is_template = false
  template_apply_width = false
  template_apply_height = false
  template_apply_posx = false
  template_apply_posy = false
  template_apply_opacity = false
  template_apply_visibility = false
  template_apply_label = false
  template_share_with = buttons
  nine_slice_slider_handle = false
  nine_slice_slider_handle_border_x = 5
  nine_slice_slider_handle_border_y = 5
  element_type = vanilla_button
{common(n, kind, 'vanilla', 0, 0, 0, 0, auto=False, extra=ident)}  is_hidden = true
  automated_button_clicks = 0
}}
"""


def layout(n):
    # Trough and bar have fixed GUI-pixel sizes centred on the screen centre: FancyMenu's auto_sizing scales an
    # element's size but not its offset, which pushed the bar off its trough at GUI sizes other than 480x270.
    meta = uid(n, 0x400)
    # Drippy's bar draws a 1 px frame at the element edge and the fill 2 px inside it, so a 160x4 fill needs a
    # 164x8 element; at height 4 the fill has no room and only the frame shows (seen in game Dec 9).
    y = BAR_Y - H // 2 - 2
    bar = f"""element {{
  source = [source:local]/config/fancymenu/assets/nxile_loading_trough.png
  repeat_texture = false
  nine_slice_texture = false
  nine_slice_texture_border_x = 5
  nine_slice_texture_border_y = 5
  image_tint = #FFFFFF
  restart_animated_on_menu_load = false
  element_type = image
{common(n, 4, 'mid-centered', -82, y, 164, 8, auto=False)}}}

element {{
  color = #6A2BD9
  element_type = drippy_vanilla_bar
{common(n, 1, 'mid-centered', -82, y, 164, 8, auto=False)}}}
"""
    return f"""type = fancymenu_layout

layout-meta {{
  identifier = drippy_loading_overlay
  render_custom_elements_behind_vanilla = false
  last_edited_time = {STAMP}
  is_enabled = true
  randommode = true
  randomgroup = 1
  randomonlyfirsttime = false
  layout_index = 0
  [loading_requirement_container_meta:{meta}] = [groups:][instances:]
}}

menu_background {{
  image_path = [source:local]/config/fancymenu/assets/nxile_loading_{n}.png
  slide = false
  repeat_texture = false
  parallax = false
  parallax_intensity = 0.02
  invert_parallax = false
  restart_animated_on_menu_load = false
  instance_identifier = {uid(n, 0x500)}
  background_type = image
}}

customization {{
  action = backgroundoptions
  keepaspectratio = true
}}

layout_action_executable_blocks {{
}}

{bar}
{hidden_vanilla(n, 2, 'mojang_logo')}
{hidden_vanilla(n, 3, 'progress_bar')}"""


def main():
    out = pathlib.Path(sys.argv[1]) / "config" / "fancymenu" / "customization"
    out.mkdir(parents=True, exist_ok=True)
    for n in range(1, TIPS + 1):
        (out / f"nxile_loading_{n}_layout.txt").write_text(layout(n), encoding="utf-8", newline="\n")
    print("wrote", TIPS, "layouts to", out)


if __name__ == "__main__":
    main()
