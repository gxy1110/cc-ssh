package com.ccssh.android.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

object CcSshIcons {
    val hosts = Icons.Filled.Home
    val terminal = vectorIcon(
        "Terminal",
        "M4 5C2.9 5 2 5.9 2 7V17C2 18.1 2.9 19 4 19H20C21.1 19 22 18.1 22 17V7C22 5.9 21.1 5 20 5H4Z " +
            "M4 7H20V17H4V7Z M6.5 9.5L9.5 12L6.5 14.5L7.8 15.8L12 12L7.8 8.2L6.5 9.5Z M12.5 14H17.5V15.6H12.5V14Z",
    )
    val files = vectorIcon("Folder", "M2 5Q2 3 4 3H10L13 6H20Q22 6 22 8V19Q22 21 20 21H4Q2 21 2 19Z")
    val mcp = vectorIcon(
        "MCP",
        "M12 2A2 2 0 0 1 14 4C14 4.74 13.6 5.39 13 5.73V7H18A2 2 0 0 1 20 9V17A2 2 0 0 1 18 19H6A2 2 0 0 1 4 17V9A2 2 0 0 1 6 7H11V5.73C10.4 5.39 10 4.74 10 4A2 2 0 0 1 12 2Z " +
            "M6 9V17H18V9H6Z M9 11.5A1.5 1.5 0 1 1 9 14.5A1.5 1.5 0 1 1 9 11.5Z M15 11.5A1.5 1.5 0 1 1 15 14.5A1.5 1.5 0 1 1 15 11.5Z",
    )
    val settings = Icons.Filled.Settings
    val add = Icons.Filled.Add
    val lock = Icons.Filled.Lock
    val refresh = Icons.Filled.Refresh
    val edit = Icons.Filled.Edit
    val delete = Icons.Filled.Delete
    val play = Icons.Filled.PlayArrow
    val check = Icons.Filled.Check
    val info = Icons.Filled.Info
    val star = Icons.Filled.Star

    private fun vectorIcon(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            fill = SolidColor(Color.Black),
        ).build()
}
