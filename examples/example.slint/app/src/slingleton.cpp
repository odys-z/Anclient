#include "slingleton.h"
#include "thumbnailer.h"

using namespace anson;

AstMap  Slingleton::asts;
JsonOpt Slingleton::opts{&asts};

AstMap  Slingleton::registry_asts;
JsonOpt Slingleton::registry_opts{&registry_asts};

Slingleton* Slingleton::instance = nullptr;
DesktopSettings Slingleton::appsettings;

Slingleton::Slingleton() = default;
Slingleton::~Slingleton() = default;

void Slingleton::setup_thumbnailer() {
    // A delivery is set into its row on the UI thread, unless another folder was loaded meanwhile.
    thumbnailer = std::make_unique<Thumbnailer>([appwin = window_weak](Thumbnailer::Delivery d) {
        slint::invoke_from_event_loop([appwin, d = std::move(d)]() {
            if (!d.is_current()) return;
            if (auto app = appwin.lock()) {
                auto rows = (*app)->global<ExplorerState>().get_model().synfilelist;
                if (!rows || d.job.index >= rows->row_count()) return;
                auto row = rows->row_data(d.job.index);
                if (!row || std::string_view(row->fullpath) != d.job.fullpath) return;

                row->thumb = slint::Image(slint::SharedPixelBuffer<slint::Rgb8Pixel>(
                    d.image->width, d.image->height,
                    reinterpret_cast<const slint::Rgb8Pixel*>(d.image->rgb.data())));
                rows->set_row_data(d.job.index, *row);
            }
        });
    });
}

void Slingleton::setup_viewer() {
    // Shown only if the viewer still shows that file: the user may have clicked another one meanwhile.
    viewer = std::make_unique<ViewerLoader>([appwin = window_weak](ViewerLoader::Delivery d) {
        slint::invoke_from_event_loop([appwin, d = std::move(d)]() {
            if (auto app = appwin.lock()) {
                auto model = (*app)->global<ExplorerState>().get_model();
                if (std::string_view(model.viewing.fullpath) != d.fullpath) return;

                if (d.image)
                    model.view_image = slint::Image(slint::SharedPixelBuffer<slint::Rgba8Pixel>(
                        d.image->width, d.image->height,
                        reinterpret_cast<const slint::Rgba8Pixel*>(d.image->rgba.data())));
                else
                    model.view_status = "This picture can't be displayed.";
                (*app)->global<ExplorerState>().set_model(model);
            }
        });
    });
}

bool Slingleton::load_settings(const string& settings_json, const JsonOpt& opts) {
    try {
        Anson::from_file(settings_json, appsettings, &opts);

    } catch (AnsonException e) {
        anerror(e.what());
        return false;
    }
    return true;
}

void Slingleton::setup_doclientier(const slint::ComponentWeakHandle<App>& appwin, const JsonOpt* ctx) {
    AsynClienter::onErr = [appwin](MsgCode::Code c, const string& e, vector<string>args) {
        if (!instance->validsettings()) {
            insert_synstatus(appwin, e);
        }
    };

    if (doclientier) {
        doclientier->turndown_synlink();
        delete doclientier;
        doclientier = nullptr;
    }

    if (ctx == nullptr)
        ctx = &opts;

    doclientier = new AsynClienter(appwin, appsettings, {appsettings.synode_jserv, ctx}, [appwin](connect_state connstates) {
        instance->constates = connstates;
        slint::invoke_from_event_loop([appwin]() {
            if (auto app = appwin.lock()) {
                auto data = (*app)->global<ExplorerState>().get_model();
                data.synode_linked = instance->constates.synlink == connect_state::online;
                (*app)->global<ExplorerState>().set_model(data);
            }});
    });

    doclientier->on_logged_in = [](const string& id, const string& name, shared_ptr<DocProfile> prf) {
        slint::invoke_from_event_loop([id, name, prf]() { instance->logged_in(id, name, prf); });
    };
}

void Slingleton::setup_regclient()  {
    JServUrl regjserv{appsettings.regiserv, &registry_opts};

    OnLink onbeat = [](connect_state conn) {
        anlog("registry connect_state: "s + conn.registlink);
    };

    registryClient = new RegistryClient(appsettings, regjserv,
                                        onbeat, AsynClienter::onErr);

    registryClient->market  = appsettings.market_id;
    registryClient->orgid   = appsettings.org;
    registryClient->orgname = appsettings.org_name;
}
