package app.scriptmanager.domain.variables

/** An example variables array that uses all 22 controls plus conditional visibility. */
object VariableSamples {
    val ALL_CONTROLS: String = """
[
{"name":"url","type":"text","label":"Video URL","required":true,"placeholder":"https://...","group":"Source","order":1},
{"name":"notes","type":"multiline","label":"Notes","group":"Source","order":2},
{"name":"user_name","type":"text","label":"User name","prefix":"@","group":"Account"},
{"name":"password","type":"password","label":"Password","group":"Account"},
{"name":"api_key","type":"secret","label":"API key","group":"Account"},
{"name":"retries","type":"number","label":"Retries","default":3,"min":0,"max":10,"group":"Options"},
{"name":"ratio","type":"decimal","label":"Ratio","default":1.5,"min":0,"max":4,"format":"%.2f","group":"Options"},
{"name":"mode","type":"dropdown","label":"Mode","default":"video","options":[{"label":"Video","value":"video"},{"label":"Audio only","value":"audio"},{"label":"Playlist","value":"playlist"}],"group":"Options"},
{"name":"quality","type":"radio","label":"Quality","default":"1080","options":["best","1080","720","480"],"visible_if":{"var":"mode","op":"ne","value":"audio"},"group":"Options"},
{"name":"playlist_items","type":"text","label":"Playlist items","placeholder":"1-5","visible_if":{"var":"mode","op":"eq","value":"playlist"},"group":"Options"},
{"name":"subtitles","type":"checkbox","label":"Download subtitles","default":false,"group":"Options"},
{"name":"sub_lang","type":"segmented","label":"Subtitle language","default":"en","options":["en","bn","hi"],"visible_if":{"var":"subtitles"},"group":"Options"},
{"name":"notify","type":"switch","label":"Notify when done","default":true,"group":"Options"},
{"name":"speed_limit","type":"slider","label":"Speed limit (0 = none)","min":0,"max":100,"step":5,"default":0,"format":"%.0f","suffix":" MB/s","group":"Limits"},
{"name":"time_window","type":"range_slider","label":"Allowed hours","min":0,"max":24,"step":1,"default":[8,20],"group":"Limits"},
{"name":"cookies_file","type":"file_picker","label":"Cookies file","group":"Files"},
{"name":"output_dir","type":"folder_picker","label":"Output folder","required":true,"group":"Files"},
{"name":"start_date","type":"date_picker","label":"Start date","default":"2026-01-01","group":"Schedule"},
{"name":"start_time","type":"time_picker","label":"Start time","default":"08:30","group":"Schedule"},
{"name":"accent","type":"color_picker","label":"Accent color","default":"#1B6EF3","group":"Schedule"},
{"name":"formats","type":"multi_select","label":"Formats","default":["mp4"],"options":["mp4","mkv","webm"],"group":"Schedule"},
{"name":"reset_mode","type":"button","label":"Reset mode to video","action":{"set":{"mode":"video"}},"group":"Schedule"},
{"name":"version_info","type":"read_only","label":"Profile version","default":"1.0","group":"About"},
{"name":"help","type":"info","label":"About this form","default":"Values reach the script as VAR_<name> environment variables.","group":"About"}
]
""".trimIndent()
}
