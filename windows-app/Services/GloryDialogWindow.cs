using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Shapes;
using Application = System.Windows.Application;
using Brush = System.Windows.Media.Brush;
using Brushes = System.Windows.Media.Brushes;
using Button = System.Windows.Controls.Button;
using Color = System.Windows.Media.Color;
using ColorConverter = System.Windows.Media.ColorConverter;
using Cursors = System.Windows.Input.Cursors;
using FlowDirection = System.Windows.FlowDirection;
using HorizontalAlignment = System.Windows.HorizontalAlignment;
using Key = System.Windows.Input.Key;
using Orientation = System.Windows.Controls.Orientation;
using VerticalAlignment = System.Windows.VerticalAlignment;

namespace GloryVpn.Windows.Services;

public enum GloryDialogKind
{
    Info,
    Success,
    Warning,
    Error,
    Confirm
}

/// <summary>
/// Custom frameless dark/light glass dialog matching Glory VPN's exact cyan-indigo aesthetic.
/// Replaces all standard gray Win32 MessageBox popups across the Windows desktop client.
/// </summary>
public sealed class GloryDialogWindow : Window
{
    private GloryDialogWindow(
        string title,
        string message,
        GloryDialogKind kind,
        bool isPersian,
        string primaryText,
        string? secondaryText)
    {
        Title = title;
        Width = 348;
        SizeToContent = SizeToContent.Height;
        WindowStyle = WindowStyle.None;
        AllowsTransparency = true;
        Background = Brushes.Transparent;
        ResizeMode = ResizeMode.NoResize;
        Topmost = true;
        ShowInTaskbar = false;
        WindowStartupLocation = Application.Current?.MainWindow is { IsVisible: true }
            ? WindowStartupLocation.CenterOwner
            : WindowStartupLocation.CenterScreen;

        if (Application.Current?.MainWindow is { IsVisible: true } owner && owner != this)
        {
            Owner = owner;
        }

        var accentHex = kind switch
        {
            GloryDialogKind.Error => "#F43F5E",
            GloryDialogKind.Warning => "#F59E0B",
            GloryDialogKind.Success => "#10B981",
            GloryDialogKind.Confirm => "#6366F1",
            _ => "#22D3EE"
        };
        var accentSoftHex = kind switch
        {
            GloryDialogKind.Error => "#26F43F5E",
            GloryDialogKind.Warning => "#26F59E0B",
            GloryDialogKind.Success => "#2610B981",
            GloryDialogKind.Confirm => "#266366F1",
            _ => "#2622D3EE"
        };
        var iconGlyph = kind switch
        {
            GloryDialogKind.Error => "!",
            GloryDialogKind.Warning => "⚠",
            GloryDialogKind.Success => "✓",
            GloryDialogKind.Confirm => "?",
            _ => "i"
        };

        var accentBrush = HexBrush(accentHex);
        var accentSoftBrush = HexBrush(accentSoftHex);
        var cardBrush = ResolveBrush("CardBrush", "#111B33");
        var surfaceBrush = ResolveBrush("SurfaceBrush", "#0D1528");
        var borderBrush = ResolveBrush("BorderBrushTheme", "#22345A");
        var textPrimary = ResolveBrush("TextPrimaryBrush", "#F8FAFC");
        var textSecondary = ResolveBrush("TextSecondaryBrush", "#CBD5E1");
        var elevatedBrush = ResolveBrush("ElevatedBrush", "#172542");

        var rootContainer = new Border
        {
            Margin = new Thickness(14),
            CornerRadius = new CornerRadius(18),
            Background = cardBrush,
            BorderBrush = borderBrush,
            BorderThickness = new Thickness(1.2),
            FlowDirection = isPersian ? FlowDirection.RightToLeft : FlowDirection.LeftToRight,
            Effect = new DropShadowEffect
            {
                Color = Colors.Black,
                BlurRadius = 24,
                ShadowDepth = 6,
                Opacity = 0.55
            }
        };

        var outerStack = new StackPanel();

        // Top subtle accent strip + draggable header
        var headerBorder = new Border
        {
            Background = surfaceBrush,
            CornerRadius = new CornerRadius(17, 17, 0, 0),
            BorderBrush = borderBrush,
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(16, 12, 16, 12)
        };
        headerBorder.MouseLeftButtonDown += (_, e) =>
        {
            if (e.LeftButton == MouseButtonState.Pressed)
            {
                try { DragMove(); } catch { }
            }
        };

        var headerGrid = new Grid();
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var iconBadge = new Border
        {
            Width = 34,
            Height = 34,
            CornerRadius = new CornerRadius(10),
            Background = accentSoftBrush,
            BorderBrush = accentBrush,
            BorderThickness = new Thickness(1),
            Margin = isPersian ? new Thickness(10, 0, 0, 0) : new Thickness(0, 0, 10, 0),
            Child = new TextBlock
            {
                Text = iconGlyph,
                FontSize = 16,
                FontWeight = FontWeights.ExtraBold,
                Foreground = accentBrush,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            }
        };
        Grid.SetColumn(iconBadge, 0);

        var titleStack = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        titleStack.Children.Add(new TextBlock
        {
            Text = title,
            FontSize = 13.5,
            FontWeight = FontWeights.Bold,
            Foreground = textPrimary,
            TextTrimming = TextTrimming.CharacterEllipsis
        });
        titleStack.Children.Add(new TextBlock
        {
            Text = "GLORY VPN",
            FontSize = 9.5,
            FontWeight = FontWeights.SemiBold,
            Foreground = accentBrush,
            Margin = new Thickness(0, 1, 0, 0)
        });
        Grid.SetColumn(titleStack, 1);

        headerGrid.Children.Add(iconBadge);
        headerGrid.Children.Add(titleStack);
        headerBorder.Child = headerGrid;
        outerStack.Children.Add(headerBorder);

        // Message body
        var bodyBorder = new Border
        {
            Padding = new Thickness(18, 16, 18, 14)
        };
        bodyBorder.Child = new TextBlock
        {
            Text = message,
            FontSize = 12.5,
            LineHeight = 20,
            Foreground = textSecondary,
            TextWrapping = TextWrapping.Wrap
        };
        outerStack.Children.Add(bodyBorder);

        // Action buttons footer
        var footerPanel = new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Right,
            Margin = new Thickness(16, 2, 16, 16)
        };

        if (!string.IsNullOrWhiteSpace(secondaryText))
        {
            var cancelBtn = BuildActionButton(
                text: secondaryText!,
                background: elevatedBrush,
                foreground: textPrimary,
                border: borderBrush,
                isPrimary: false
            );
            cancelBtn.Margin = isPersian ? new Thickness(8, 0, 0, 0) : new Thickness(0, 0, 8, 0);
            cancelBtn.Click += (_, _) =>
            {
                DialogResult = false;
                Close();
            };
            footerPanel.Children.Add(cancelBtn);
        }

        var okBtn = BuildActionButton(
            text: primaryText,
            background: accentBrush,
            foreground: HexBrush("#FFFFFF"),
            border: accentBrush,
            isPrimary: true
        );
        okBtn.Click += (_, _) =>
        {
            DialogResult = true;
            Close();
        };
        footerPanel.Children.Add(okBtn);
        outerStack.Children.Add(footerPanel);

        rootContainer.Child = outerStack;
        Content = rootContainer;

        PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape)
            {
                DialogResult = false;
                Close();
            }
            else if (e.Key == Key.Enter)
            {
                DialogResult = true;
                Close();
            }
        };
    }

    public static void ShowInfo(string message, string? title = null, bool isPersian = true)
    {
        var dlg = new GloryDialogWindow(
            title: title ?? (isPersian ? "اطلاع‌رسانی" : "Notice"),
            message: message,
            kind: GloryDialogKind.Info,
            isPersian: isPersian,
            primaryText: isPersian ? "باشه" : "OK",
            secondaryText: null
        );
        dlg.ShowDialog();
    }

    public static void ShowError(string message, string? title = null, bool isPersian = true)
    {
        var dlg = new GloryDialogWindow(
            title: title ?? (isPersian ? "خطا" : "Error"),
            message: message,
            kind: GloryDialogKind.Error,
            isPersian: isPersian,
            primaryText: isPersian ? "متوجه شدم" : "Got it",
            secondaryText: null
        );
        dlg.ShowDialog();
    }

    public static bool ShowConfirm(
        string message,
        string? title = null,
        string? confirmText = null,
        string? cancelText = null,
        bool isPersian = true)
    {
        var dlg = new GloryDialogWindow(
            title: title ?? (isPersian ? "تایید عملیات" : "Confirm"),
            message: message,
            kind: GloryDialogKind.Confirm,
            isPersian: isPersian,
            primaryText: confirmText ?? (isPersian ? "تایید" : "Confirm"),
            secondaryText: cancelText ?? (isPersian ? "انصراف" : "Cancel")
        );
        return dlg.ShowDialog() == true;
    }

    private static Button BuildActionButton(string text, Brush background, Brush foreground, Brush border, bool isPrimary)
    {
        var btn = new Button
        {
            Content = text,
            MinWidth = 86,
            Height = 34,
            Padding = new Thickness(16, 0, 16, 0),
            FontSize = 12,
            FontWeight = isPrimary ? FontWeights.Bold : FontWeights.SemiBold,
            Foreground = foreground,
            Background = background,
            BorderBrush = border,
            BorderThickness = new Thickness(1),
            Cursor = Cursors.Hand
        };

        var template = new ControlTemplate(typeof(Button));
        var borderFactory = new FrameworkElementFactory(typeof(Border));
        borderFactory.SetValue(Border.CornerRadiusProperty, new CornerRadius(10));
        borderFactory.SetValue(Border.BackgroundProperty, new TemplateBindingExtension(Button.BackgroundProperty));
        borderFactory.SetValue(Border.BorderBrushProperty, new TemplateBindingExtension(Button.BorderBrushProperty));
        borderFactory.SetValue(Border.BorderThicknessProperty, new TemplateBindingExtension(Button.BorderThicknessProperty));
        borderFactory.SetValue(Border.PaddingProperty, new TemplateBindingExtension(Button.PaddingProperty));

        var presenterFactory = new FrameworkElementFactory(typeof(ContentPresenter));
        presenterFactory.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Center);
        presenterFactory.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center);
        borderFactory.AppendChild(presenterFactory);

        template.VisualTree = borderFactory;
        btn.Template = template;
        return btn;
    }

    private static Brush ResolveBrush(string key, string fallbackHex)
    {
        if (Application.Current?.TryFindResource(key) is Brush b)
            return b;
        return HexBrush(fallbackHex);
    }

    private static SolidColorBrush HexBrush(string hex)
    {
        var c = (Color)ColorConverter.ConvertFromString(hex);
        var b = new SolidColorBrush(c);
        b.Freeze();
        return b;
    }
}
